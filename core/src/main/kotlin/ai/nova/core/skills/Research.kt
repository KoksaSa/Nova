package ai.nova.core.skills

import ai.nova.core.data.NovaJson
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Поиск ответа на любой вопрос: собирает факты из открытых источников (Википедия, короткие ответы
 * DuckDuckGo, новости по теме) и отдаёт их модели — она формулирует ответ своими словами.
 *
 * Всё без ключей и регистрации: на телефоне нет настроек, которые человеку пришлось бы заполнять.
 * Если ни один источник не ответил, вопрос всё равно уходит модели — она ответит тем, что знает.
 */
class ResearchService(
    private val http: HttpClient,
    private val wiki: WikiService = WikiService(http),
) {
    /** Один факт из интернета: короткий текст, откуда он и ссылка на источник. */
    data class Fact(val text: String, val source: String, val url: String? = null)

    data class Dossier(val question: String, val query: String, val facts: List<Fact>) {
        val isEmpty: Boolean get() = facts.isEmpty()
        /** Как факты выглядят для модели: пунктами, без разметки. */
        fun prompt(): String = facts.joinToString("\n") { "- ${it.text} (${it.source})" }
        /** Ссылка на лучший источник — остаётся в истории, чтобы можно было открыть. */
        val link: String? get() = facts.firstOrNull { !it.url.isNullOrBlank() }?.url
    }

    private val cache = TtlCache<String, List<Fact>>(15 * 60_000L)

    suspend fun gather(question: String): Dossier {
        val query = queryOf(question)
        if (query.isEmpty()) return Dossier(question, query, emptyList())
        val key = query.lowercase()
        cache.get(key)?.let { return Dossier(question, query, it) }
        val facts = coroutineScope {
            // У каждого источника свой срок: медленная новостная лента не должна держать ответ.
            val wikiFact = async { timeout { wikiFact(query) } }
            val answers = async { timeout { instantAnswers(query) }.orEmpty() }
            val newsFacts = async { timeout { news(query) }.orEmpty() }
            (listOfNotNull(wikiFact.await()) + answers.await() + newsFacts.await())
                .distinctBy { it.text.take(60).lowercase() }
                .take(MAX_FACTS)
        }
        cache.put(key, facts)
        return Dossier(question, query, facts)
    }

    /** Вопрос → поисковая фраза: убираем обращение, вежливость и вопросительные обороты. */
    fun queryOf(question: String): String = question.trim()
        .replace(Regex("""(?iu)\bнова\b"""), " ")
        .replace(Regex("""(?iu)^\s*(?:а|и|ну|так)\s+"""), " ")
        .replace(Regex("""(?iu)^\s*(?:скажи|расскажи|подскажи|объясни|ответь|напомни|мне|пожалуйста|пожалуй)\s+"""), " ")
        // «что такое фотосинтез», «кто такой месси» — в Википедии ищется сам предмет, а не оборот.
        .replace(Regex("""(?iu)^\s*(?:а\s+)?(?:что\s+(?:это\s+)?такое|что\s+за|кто\s+(?:это\s+)?так(?:ой|ая|ие)|кто\s+таков)\s+"""), " ")
        .replace(Regex("""(?iu)\s+(?:пожалуйста|пожалуй)\s*$"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim().trim('.', ',', '!', '?', ':', ';', '«', '»', '"')

    private suspend fun wikiFact(query: String): Fact? {
        val article = orNull { wiki.lookup(query) } ?: return null
        // Заголовок статьи помогает модели понять, о чём факт.
        return Fact(article.extract.take(MAX_FACT_CHARS).trim(), "Википедия: ${article.title}", article.url)
    }

    /**
     * Короткие ответы DuckDuckGo: у вопросов «кто такой», «что такое», «сколько» там часто есть
     * готовый абзац и связанные пункты. Без ключей и регистрации.
     */
    private suspend fun instantAnswers(query: String): List<Fact> {
        val url = "https://api.duckduckgo.com/?q=${query.encodeURLParameter()}&format=json&no_html=1&no_redirect=1&skip_disambig=1&kl=ru-ru"
        val body = orNull { http.fetchText(url) } ?: return emptyList()
        val root = orNull { NovaJson.parseToJsonElement(body).jsonObject } ?: return emptyList()
        val facts = ArrayList<Fact>()
        val abstract = root.text("AbstractText")?.takeIf { it.isNotBlank() }
        if (!abstract.isNullOrBlank()) {
            val source = root.text("AbstractSource").orEmpty()
            val link = root.text("AbstractURL")
            facts += Fact(clean(abstract).take(MAX_FACT_CHARS), if (source.isBlank()) "DuckDuckGo" else source, link)
        }
        val heading = root.text("Heading")?.takeIf { it.isNotBlank() }
        val answer = root.text("Answer")?.takeIf { it.isNotBlank() }
        if (!answer.isNullOrBlank()) facts += Fact(clean("$heading $answer").trim(), "DuckDuckGo", root.text("AbstractURL"))
        (root["RelatedTopics"] as? JsonArray)?.forEach { node ->
            val obj = node as? JsonObject ?: return@forEach
            val text = obj.text("Text")?.takeIf { it.isNotBlank() } ?: return@forEach
            facts += Fact(clean(text).take(MAX_FACT_CHARS), "DuckDuckGo", (obj["FirstURL"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull)
        }
        return facts.take(MAX_DDG_FACTS)
    }

    /** Свежие новости по теме: для вопросов «что случилось», «какая игра получила награду». */
    private suspend fun news(query: String): List<Fact> {
        val q = query.encodeURLParameter()
        val urls = listOf(
            "https://www.bing.com/news/search?q=$q&format=RSS&setlang=ru&cc=RU",
            "https://news.google.com/rss/search?q=$q&hl=ru&gl=RU&ceid=RU:ru",
        )
        for (url in urls) {
            val ua = if (url.contains("bing.com")) BROWSER_USER_AGENT else NOVA_USER_AGENT
            val items = orNull { NewsService.parseRss(http.fetchText(url, ua)) }.orEmpty().filter { it.title.length > 20 }
            if (items.isNotEmpty()) {
                return items.take(MAX_NEWS_FACTS).map { item ->
                    val lead = item.description?.let { clean(it) }?.takeIf { it.length > 40 }
                    Fact(
                        listOfNotNull(item.title, lead).joinToString(". ").take(MAX_FACT_CHARS),
                        item.source?.let { "Новости: $it" } ?: "Новости",
                        item.link,
                    )
                }
            }
        }
        return emptyList()
    }

    /** Ключевые слова вопроса — для источников, которые ищут по словам, а не по фразе. */
    fun keywords(question: String): String = RuTokenizer.tokenize(queryOf(question))
        .filter { !it.isNumber && !it.isTime && it.norm.length >= 3 && it.norm !in STOP }
        .joinToString(" ") { it.text }

    private fun clean(text: String): String = text
        .replace(Regex("""<[^>]+>"""), " ")
        .replace(Regex("""&(?:quot|#39|apos);"""), "'")
        .replace(Regex("""&(?:amp);"""), "&")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** Источник не успел — идём дальше: ответ важнее полноты. */
    private suspend fun <T> timeout(block: suspend () -> T): T? = withTimeoutOrNull(SOURCE_TIMEOUT_MS) { block() }

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(TAG, "Источник не ответил: ${e.message}")
        null
    }

    companion object {
        private const val TAG = "Research"
        private const val MAX_FACTS = 8
        private const val MAX_DDG_FACTS = 3
        private const val MAX_NEWS_FACTS = 4
        private const val MAX_FACT_CHARS = 420
        /** Сколько ждём один источник: ответ важнее полноты. */
        private const val SOURCE_TIMEOUT_MS = 3000L

        /** Что не несёт смысла в поисковой фразе. */
        private val STOP = setOf(
            "что", "кто", "как", "какой", "какая", "какое", "какие", "каким", "чем", "где", "когда", "почему", "зачем",
            "сколько", "откуда", "куда", "это", "такое", "такой", "был", "была", "было", "были", "есть", "для", "про",
            "об", "обо", "при", "над", "под", "без", "или", "если", "ещё", "еще", "самый", "самая", "самые",
        )
    }
}
