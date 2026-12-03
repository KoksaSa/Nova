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
    fun безИнтернетаОтветОстаётсяЧестным() = runBlocking {
        val engine = MockEngine { respond("", HttpStatusCode.ServiceUnavailable) }
        val manager = ResearchManager(HttpClient(engine))
        val research = manager.research("что такое Марс")
        assertFalse(research.found)
        assertTrue(research.notes.isNotEmpty())
    }
}
