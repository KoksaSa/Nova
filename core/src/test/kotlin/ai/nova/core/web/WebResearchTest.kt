package ai.nova.core.web

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Интернет-исследование: адреса, отбор источников, разбор страниц, ссылки и озвучка. */
class WebResearchTest {

    @Test
    fun закрываетВнутренниеАдреса() {
        assertFalse(UrlGuard.allowed("http://localhost:8080/admin"))
        assertFalse(UrlGuard.allowed("http://127.0.0.1/"))
        assertFalse(UrlGuard.allowed("http://192.168.1.1/router"))
        assertFalse(UrlGuard.allowed("http://169.254.169.254/latest/meta-data"))
        assertFalse(UrlGuard.allowed("http://10.0.0.5/"))
        assertFalse(UrlGuard.allowed("http://[::1]/"))
        assertFalse(UrlGuard.allowed("ftp://example.com/file"))
        assertTrue(UrlGuard.allowed("https://ru.wikipedia.org/wiki/Марс"))
        assertTrue(UrlGuard.allowed("https://example.com/статья"))
    }

    @Test
    fun разворачиваетРедиректПоисковика() {
        val ddg = "//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpage&rut=1"
        assertEquals("https://example.com/page", UrlGuard.normalize(ddg))
        assertNull(UrlGuard.normalize("javascript:alert(1)"))
    }

    @Test
    fun разбираетВыдачуПоиска() {
        val html = """
            <div class="result__body">
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fru.wikipedia.org%2Fwiki%2FМарс">Марс — Википедия</a>
            <a class="result__snippet" href="#">Марс — четвёртая планета от Солнца</a>
            </div>
        """.trimIndent()
        val hits = WebSearchService(HttpClient(MockEngine { respond("") })).parseSearchPage(html)
        assertEquals(1, hits.size)
        assertEquals("https://ru.wikipedia.org/wiki/Марс", hits[0].url)
        assertEquals("Марс — Википедия", hits[0].title)
        assertTrue(hits[0].snippet.contains("четвёртая планета"))
    }

    @Test
    fun берётОДваАдресаССайтаИУбираетМусор() {
        val hits = listOf(
            WebHit("Раз", "https://example.com/a", "короткая"),
            WebHit("Два", "https://example.com/b", "короткая"),
            WebHit("Три", "https://example.com/c", "короткая"),
            WebHit("Пост", "https://www.facebook.com/post/1", "текст"),
            WebHit("Статья", "https://ru.wikipedia.org/wiki/Марс", "достаточно длинная выдержка, чтобы её оценили выше"),
        )
        val kept = SourceVerifier.keep(hits, max = 6)
        assertEquals(2, kept.count { it.url.contains("example.com") })
        assertTrue(kept.none { it.url.contains("facebook") })
        // Доверенный источник с хорошей выдержкой — первым.
        assertEquals("https://ru.wikipedia.org/wiki/Марс", kept.first().url)
    }

    @Test
    fun достаётТекстСтраницыБезРазметкиИСкриптов() {
        val html = """
            <html><head><script>var tracking = 'не текст';</script></head>
            <body>
            <nav>Главная Новости Ещё</nav>
            <p>Марс — четвёртая по удалённости от Солнца планета Солнечной системы, названная в честь Марса.</p>
            <p>Его поверхность покрыта кратерами и оксидом железа, что придаёт планете красноватый оттенок.</p>
            <div>© 2026 Все права защищены</div>
            </body></html>
        """.trimIndent()
        val text = ContentExtractor.text(html)
        assertTrue(text.contains("четвёртая по удалённости"))
        assertTrue(text.contains("оксидом железа"))
        assertFalse(text.contains("tracking"))
        assertFalse(text.contains("Все права защищены"))
        assertFalse(text.contains("<"), "в тексте осталась разметка: $text")
    }

    @Test
    fun читаетДатуПубликации() {
        val html = """<meta property="article:published_time" content="2026-02-14T10:00:00Z">"""
        assertEquals("2026-02-14", ContentExtractor.published(html))
    }

    @Test
    fun очищаетВопросДляПоиска() {
        val queries = QueryBuilder.queries("Нова, расскажи, что такое чёрная дыра?")
        assertEquals("чёрная дыра", queries.first())
        assertTrue(queries.drop(1).all { it.contains("чёрная") })
    }

    @Test
    fun источникиПоказываютсяНаЭкранеИНеЧитаютсяВслух() {
        val sources = listOf(
            WebSource("Марс — Википедия", "ru.wikipedia.org", "https://ru.wikipedia.org/wiki/Марс", null, "2026-12-03", "текст"),
            WebSource("Mars", "nasa.gov", "https://nasa.gov/mars", "2026-01-01", "2026-12-03", "текст"),
        )
        val display = AnswerFormatter.display("Марс — четвёртая планета.", sources)
        assertTrue(display.contains(CitationManager.HEADER))
        assertTrue(display.contains("https://ru.wikipedia.org/wiki/Марс"))
        val spoken = AnswerFormatter.spoken("Марс — четвёртая планета.", sources)
        assertFalse(spoken.contains("http"), "адрес попал в озвучку: $spoken")
        assertTrue(spoken.startsWith("Марс — четвёртая планета."))
        // Блок источников не остаётся в тексте, который уходит модели и в озвучку.
        assertEquals("Марс — четвёртая планета.", CitationManager.strip(display))
        assertEquals(2, CitationManager.parse(display).size)
    }

    /** Модель любит повторяться и приписывать свои ссылки — в ответе это выглядит как «сказала дважды». */
    @Test
    fun повторИСвоиСсылкиУбираютсяИзОтвета() {
        val answer = """
            Зимородок — небольшая яркая птица.
            Зимородок — небольшая яркая птица.
            **Внешний вид.** Яркое оперение и длинный клюв.

            Вот ссылки на информацию: https://example.com/zimorodok
            Подробнее: [Википедия](https://ru.wikipedia.org/wiki/Зимородок).
        """.trimIndent()
        val clean = AnswerFormatter.tidy(answer)
        assertEquals(1, Regex("небольшая яркая птица").findAll(clean).count(), "предложение повторилось: $clean")
        assertFalse(clean.contains("example.com"), "ссылка модели осталась: $clean")
        assertFalse(clean.contains("Вот ссылки"), "пустая строка про ссылки осталась: $clean")
        assertTrue(clean.contains("**Внешний вид.**"), "разметка разделов потерялась: $clean")
        // «Подробнее: …» — тоже фраза про ссылки: настоящие источники приложение покажет ниже.
        assertFalse(clean.contains("Подробнее"), "обрывок про ссылки остался: $clean")
    }

    @Test
    fun ссылкаВнутриАбзацаТожеУбирается() {
        // Так ответила модель на телефоне: ссылка без адреса и «Вот ссылки» в конце абзаца.
        val answer = "Зимородок — птица, которая стремится к солнцу. Вот ссылки на информацию: [зимородок]( зимородок)"
        val clean = AnswerFormatter.tidy(answer)
        assertFalse(clean.contains("Вот ссылки"), "фраза про ссылки осталась: $clean")
        assertFalse(clean.contains("[зимородок]("), "битая ссылка осталась: $clean")
        assertTrue(clean.startsWith("Зимородок — птица"), clean)
    }

    @Test
    fun материалыМоделиОграниченыПоОбъёму() {
        val sources = (1..8).map {
            WebSource("Источник $it", "site$it.ru", "https://site$it.ru/a", null, "2026-12-03", "я".repeat(900))
        }
        val prompt = ResearchAnalyzer.prompt("что такое марс", sources)
        assertTrue(prompt.contains("внешние данные"), "модель не предупреждена о недоверенных данных")
        assertTrue(prompt.length < 4000, "материалы не влезли в контекст: ${prompt.length}")
    }

    @Test
    fun исследованиеСобираетНесколькоИсточников() = runBlocking {
        val engine = MockEngine { req ->
            val url = req.url.toString()
            when {
                url.contains("html.duckduckgo.com") || url.contains("lite.duckduckgo.com") -> respond(
                    """
                    <a class="result__a" href="https://ru.wikipedia.org/wiki/Марс">Марс — Википедия</a>
                    <a class="result__snippet">Планета Солнечной системы</a>
                    <a class="result__a" href="https://nasa.gov/mars">Mars — NASA</a>
                    <a class="result__snippet">Mars is the fourth planet</a>
                    """.trimIndent(),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"),
                )
                url.contains("wikipedia.org") -> respond(
                    "<p>" + "Марс — четвёртая планета от Солнца, названная в честь бога войны. ".repeat(4) + "</p>",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"),
                )
                url.contains("nasa.gov") -> respond(
                    "<p>" + "Mars is the fourth planet from the Sun and the second smallest in the Solar System. ".repeat(4) + "</p>",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"),
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val manager = ResearchManager(HttpClient(engine))
        val research = manager.research("что такое Марс", LocalDate.of(2026, 12, 3))
        assertTrue(research.found, "queries=${research.queries} notes=${research.notes}")
        assertEquals(2, research.sites)
        assertTrue(research.prompt.contains("Факты из интернета"))
        assertTrue(research.sources.all { it.accessed == "2026-12-03" })
    }

    @Test
    fun одноимённыйСериалНеСчитаетсяИсточником() {
        // «Зимородок» — ещё и турецкий сериал: такая страница формально релевантна, а по сути чужая тема.
        val series = "Зимородок сериал смотреть онлайн все серии. Главный герой сериала Ферит, " +
            "актёр Афра Сарачоглу, сюжет и эпизоды, трейлер на телеканале."
        val bird = "Обыкновенный зимородок — мелкая птица семейства зимородковых. Питается рыбой."
        assertTrue(SourceVerifier.offTopic("кто такой зимородок", series))
        assertFalse(SourceVerifier.offTopic("кто такой зимородок", bird))
    }

    @Test
    fun вопросОСериалеНеОтфильтровывается() {
        val series = "Сериал Зимородок: сюжет, актёры, эпизоды и трейлер."
        assertFalse(SourceVerifier.offTopic("расскажи про сериал зимородок", series))
    }

    @Test
    fun длинныйОтветДелитсяНаАбзацы() {
        val answer = "Зимородок — мелкая птица. Живёт у воды. Питается рыбой. Гнездится в норах. " +
            "Окрас яркий, голубовато-зелёный сверху."
        val shown = AnswerFormatter.display(answer, emptyList())
        assertTrue(shown.contains("\n\n"), "ответ остался одной простынёй: $shown")
        // Определение — отдельной первой строкой, как в справке.
        assertTrue(shown.lines().first().endsWith("мелкая птица."), shown)
        // Термин выделен, а тире на месте: «**Зимородок** — мелкая птица.»
        assertTrue(shown.startsWith("**Зимородок** — мелкая птица."), shown)
    }

    /** Маленькая модель пишет простынёй: разделы справки расставляем сами, по словам-подсказкам. */
    @Test
    fun ответПоПтицеРаскладываетсяПоРазделам() {
        val answer = "Обыкновенный зимородок – маленькая и прекрасная птица. " +
            "Ее крыло имеет длину 7–8 см, а вес составляет от 25 до 45 грамм. " +
            "Окраска оперения сверху блестящая, голубовато-зеленая, а снизу – ржаво-рыжая. " +
            "Питается мелкой рыбой, которую ловит, ныряя в воду. " +
            "Обитает по берегам рек Европы и Азии."
        val shown = AnswerFormatter.display(answer, emptyList(), ai.nova.core.web.EntityKind.ANIMAL)
        assertTrue(shown.startsWith("**Обыкновенный зимородок** – маленькая"), shown)
        assertTrue(shown.contains("**Внешний вид.** Ее крыло имеет длину"), shown)
        assertTrue(shown.contains("**Образ жизни и питание.** Питается мелкой рыбой"), shown)
        assertTrue(shown.contains("**Где встречается.** Обитает по берегам"), shown)
        // Разделы идут в порядке справки, а не в порядке предложений модели.
        assertTrue(shown.indexOf("Внешний вид") < shown.indexOf("Образ жизни"), shown)
        assertTrue(shown.indexOf("Образ жизни") < shown.indexOf("Где встречается"), shown)
    }

    /** Так ответила модель на телефоне, скопировав разметку прошлого ответа: пустые заголовки. */
    @Test
    fun пустыеРазделыМоделиУбираются() {
        val answer = "**Внешний вид.**\n\n**Образ жизни.**\n" +
            "Небо голубое, потому что свет рассеивается в атмосфере.\n\n" +
            "**Где встречается.**\n\n**Где встречается.**\n\n" +
            "Лучше всего это видно в ясный день."
        val shown = AnswerFormatter.display(answer, emptyList(), ai.nova.core.web.EntityKind.ANIMAL)
        assertFalse(shown.contains("**Внешний вид.**"), shown)
        assertFalse(shown.contains("**Где встречается.**"), shown)
        assertTrue(shown.contains("Небо голубое, потому что свет рассеивается"), shown)
        assertTrue(shown.contains("Лучше всего это видно"), shown)
    }

    /** Небо — не животное: чужие теме разделы модель ставит по привычке, их быть не должно. */
    @Test
    fun чужиеТемеРазделыМоделиУбираются() {
        val answer = "Небо голубое из-за рассеяния Рэлея.\n\n" +
            "Внешний вид.\nГолубой свет рассеивается сильнее других цветов. [изображение: схема рассеяния]\n\n" +
            "Образ жизни.\nЧем ниже солнце, тем больше света проходит через атмосферу.\n\n" +
            "Где встречается.\nНебо видно в любом месте на Земле."
        val shown = AnswerFormatter.display(answer, emptyList(), ai.nova.core.web.EntityKind.UNKNOWN)
        assertFalse(shown.contains("Внешний вид"), shown)
        assertFalse(shown.contains("Образ жизни"), shown)
        assertFalse(shown.contains("изображение"), shown)
        assertTrue(shown.contains("Голубой свет рассеивается сильнее"), shown)
        assertTrue(shown.contains("Небо видно в любом месте"), shown)
    }

    /** В истории разговора модель видит ответ без заголовков: иначе она копирует разметку. */
    @Test
    fun вИсторииМоделиОтветБезЗаголовков() {
        val answer = "**Зимородок** – небольшая птица.\n\n**Внешний вид.** Крыло длиной 7–8 см.\n\n" +
            "**Где встречается.** По берегам рек."
        val flat = AnswerFormatter.withoutHeadings(answer)
        assertFalse(flat.contains("Внешний вид"), flat)
        assertFalse(flat.contains("Где встречается"), flat)
        // Название предмета в начале ответа остаётся: без него реплика теряет смысл.
        assertTrue(flat.contains("**Зимородок** – небольшая птица"), flat)
        assertTrue(flat.contains("Крыло длиной 7–8 см."), flat)
    }

    /** Так ответила модель на телефоне: абзацы, «по данным Википедии» и ни одного раздела. */
    @Test
    fun настоящийОтветМоделиПриводитсяКРазделам() {
        val answer = "Зимородок – это мелкая большеголовая птица семейства зимородковых, которая отличается " +
            "от других птиц крупной головой, с длинным прямым клювом и обитает у воды.\n\n" +
            "По данным Википедии, зимородок – это маленькая и прекрасная птица, ее крыло длиной 7-8 см, " +
            "а вес – от 25 до 45 грамм.\n\n" +
            "Окраска оперения сверху блестящая, голубовато-зеленая, а снизу – ржаво-рыжая.\n\n" +
            "Голова у этой птицы большая, клюв длинный и прямой, а крылья – большие.\n\n" +
            "Она селится по берегам рек и озёр, где ловит мелкую рыбу."
        val shown = AnswerFormatter.display(answer, emptyList(), ai.nova.core.web.EntityKind.ANIMAL)
        assertTrue(shown.startsWith("**Зимородок** – это мелкая большеголовая птица"), shown)
        assertTrue(shown.contains("**Внешний вид.**"), shown)
        assertTrue(shown.contains("**Где встречается.**"), shown)
        assertFalse(shown.contains("По данным Википедии"), "служебная ссылка осталась: $shown")
        // Абзацы прошлой разметки не остались: разделы идут блоками, а не по строке на предложение.
        assertFalse(shown.contains("\n\n\n"), shown)
    }

    @Test
    fun ответПроСериалРаскладываетсяПоДругимРазделам() {
        val answer = "Зимородок — турецкий сериал. Сюжет рассказывает о семье Кёклюдже. " +
            "Главные роли играют Афра Сарачоглу и Мерт Рамазан Демир. Смотреть его можно на платформе Netflix."
        val shown = AnswerFormatter.display(answer, emptyList(), ai.nova.core.web.EntityKind.SERIES)
        assertTrue(shown.contains("**О чём.**"), shown)
        assertTrue(shown.contains("**Герои и актёры.**"), shown)
        assertTrue(shown.contains("**Где смотреть или читать.**"), shown)
        // Про птицу в ответе о сериале нет ни слова.
        assertFalse(shown.contains("Внешний вид"), shown)
    }

    @Test
    fun ответСРазделамиНеПереформатируется() {
        val answer = "**Зимородок** — птица.\n\n**Внешний вид.** Яркое оперение. Длинный клюв."
        assertEquals(answer, AnswerFormatter.structure(answer))
    }

    @Test
    fun безИнтернетаОтветОстаётсяЧестным() = runBlocking {
        val engine = MockEngine { respond("", HttpStatusCode.ServiceUnavailable) }
        val manager = ResearchManager(HttpClient(engine))
        val research = manager.research("что такое Марс")
        assertFalse(research.found)
        assertTrue(research.notes.isNotEmpty())
    }

    /** Ответ из похожих предложений не должен схлопываться в пустоту: первое остаётся всегда. */
    @Test
    fun повторяющиесяПредложенияНеОбнуляютОтвет() {
        val answer = "Турецкий сериал Зимородок рассказывает о семье Кёклюдже. " +
            "Турецкий сериал Зимородок рассказывает о семье Кёклюдже и их жизни. " +
            "Сериал Зимородок рассказывает о семье Кёклюдже, о её жизни и проблемах."
        val shown = AnswerFormatter.display(answer, emptyList())
        assertTrue(shown.contains("Зимородок"), "ответ исчез после чистки повторов: «$shown»")
        assertTrue(shown.length >= 40, "от ответа остался огрызок: «$shown»")
    }

    /** Обращение персонажа в ответе по источникам не остаётся: это факты, а не болтовня. */
    @Test
    fun убираетОбращениеПерсонажа() {
        val answer = "Золотце, солнышко моё, тебе сегодня расскажу про зимородка. " +
            "Зимородок ловит рыбу, ныряя в воду. Золотце, тебе интересно?"
        val shown = AnswerFormatter.display(answer, emptyList())
        assertFalse(shown.contains("Золотце"), "обращение осталось: $shown")
        assertFalse(shown.contains("солнышко"), "обращение осталось: $shown")
        assertTrue(shown.contains("Зимородок"), "содержание потерялось: $shown")
    }
}
