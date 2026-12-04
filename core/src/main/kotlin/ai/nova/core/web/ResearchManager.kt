package ai.nova.core.web

import ai.nova.core.skills.TtlCache
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/**
 * Интернет-исследование по вопросу: несколько запросов → несколько независимых страниц → выжимка.
 *
 * Один запрос и один сайт дают случайный ответ. Поэтому здесь две разные формулировки, отбор
 * источников по доверию и по одному адресу с сайта, параллельная загрузка страниц и честные
 * пометки, если материала мало или источники спорят.
 *
 * Ничего не выдумывается: если страницы не открылись, [Research.found] = false и модель отвечает
 * по своим знаниям с пометкой, что проверка не удалась.
 */
class ResearchManager(
    http: HttpClient,
    private val search: WebSearchService = WebSearchService(http),
    private val fetcher: WebPageFetcher = WebPageFetcher(http),
) {
    /**
     * Итог поиска.
     *
     * @param sources страницы, которые реально прочитаны (не больше [MAX_SOURCES]).
     * @param notes что поиск не смог (мало источников, страницы не открылись) — это попадает в ответ.
     * @param online отвечал ли интернет вообще.
     */
    data class Research(
        val question: String,
        val queries: List<String>,
        val sources: List<WebSource>,
        val notes: List<String> = emptyList(),
        val online: Boolean = true,
    ) {
        val found: Boolean get() = sources.isNotEmpty()
        val sites: Int get() = sources.map { it.site }.distinct().size
        /** Подсказка модели; пустая, если искать было нечего. */
        val prompt: String get() = if (found) ResearchAnalyzer.prompt(question, sources) else ""
    }

    suspend fun research(question: String, today: LocalDate = LocalDate.now()): Research {
        val queries = QueryBuilder.queries(question)
        if (queries.isEmpty()) return Research(question, emptyList(), emptyList(), listOf("вопрос пустой"))
        val cacheKey = queries.joinToString("|").lowercase()
        cache.get(cacheKey)?.let { return it }

        val hits = coroutineScope {
            queries.map { q -> async { withTimeoutOrNull(SEARCH_TIMEOUT_MS) { search.search(q) }.orEmpty() } }
                .flatMap { it.await() }
        }
        // Неудачу не запоминаем: сеть могла пропасть на минуту, и следующий вопрос должен попробовать снова.
        if (hits.isEmpty()) return Research(question, queries, emptyList(), listOf("поиск ничего не нашёл"), online = false)
        // Берём с запасом: часть страниц отсеется как не по теме (одноимённый сериал вместо птицы).
        var sources = read(SourceVerifier.keep(hits, MAX_SOURCES + 2), question, today)
        if (sources.isEmpty()) {
            // Вся выдача оказалась про одноимённый сериал или фильм: повторяем поиск с исключением
            // чужого жанра. Без этого модель уверенно пересказывает сюжет вместо сути вопроса.
            val refined = queries.map { "$it ${SourceVerifier.excludeFiction()}" }
            val again = coroutineScope {
                refined.map { q -> async { withTimeoutOrNull(SEARCH_TIMEOUT_MS) { search.search(q) }.orEmpty() } }
                    .flatMap { it.await() }
            }
            sources = read(SourceVerifier.keep(again, MAX_SOURCES + 2), question, today)
            Logger.i(TAG, "выдача была не по теме, уточнённый поиск дал ${sources.size} источников")
        }
        val notes = buildList {
            if (sources.isEmpty()) add("подходящих источников не нашлось")
            if (sources.size < MIN_SOURCES && sources.isNotEmpty()) add("нашлось мало источников")
            if (sources.isNotEmpty() && sources.none { it.snippet.length > 200 }) add("страницы открылись только выдержками")
        }
        val research = Research(question, queries, sources, notes)
        if (research.found) cache.put(cacheKey, research)
        Logger.i(TAG, "исследование: запросов ${queries.size}, источников ${sources.size}, сайтов ${research.sites}")
        return research
    }

    /** Прочитать страницы и оставить только те, что действительно про предмет вопроса. */
    private suspend fun read(hits: List<WebHit>, question: String, today: LocalDate): List<WebSource> {
        if (hits.isEmpty()) return emptyList()
        val pages = coroutineScope {
            hits.map { hit -> hit to async { withTimeoutOrNull(PAGE_TIMEOUT_MS) { fetcher.html(hit.url) } } }
                .map { (hit, deferred) -> hit to deferred.await() }
        }
        return pages.mapNotNull { (hit, html) ->
            val text = if (html.isNullOrBlank()) "" else ContentExtractor.text(html)
            val body = text.ifBlank { hit.snippet }
            // Магазинная страница без внятного текста: вместо ответа модель пересказывает меню
            // («Научная фантастика Попаданцы Боевая фантастика…»). Такую страницу не читаем.
            if (html != null && text.length > 800 && !readable(text)) return@mapNotNull null
            if (body.isBlank()) null else WebSource(
                title = hit.title,
                site = UrlGuard.site(hit.url),
                url = hit.url,
                published = html?.let { ContentExtractor.published(it) },
                accessed = today.toString(),
                snippet = body,
            )
        }.filterNot { SourceVerifier.offTopic(question, it.snippet + " " + it.title) }
            .take(MAX_SOURCES)
    }

    /** Связный текст, а не меню: хотя бы три предложения нормальной длины. */
    private fun readable(text: String): Boolean =
        Regex("""[^.!?…]{60,}[.!?…]""").findAll(text).take(3).count() >= 3

    private val cache = TtlCache<String, Research>(20 * 60_000L)

    private companion object {
        const val TAG = "Research"
        const val MAX_SOURCES = 5
        const val MIN_SOURCES = 2
        /** Поиск и страница не должны держать ответ: лучше быстрее и по своим знаниям. */
        const val SEARCH_TIMEOUT_MS = 3000L
        const val PAGE_TIMEOUT_MS = 2500L
    }
}
