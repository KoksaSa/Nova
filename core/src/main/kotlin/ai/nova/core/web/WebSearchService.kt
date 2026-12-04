package ai.nova.core.web

import ai.nova.core.skills.BROWSER_USER_AGENT
import ai.nova.core.skills.fetchText
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Строка поисковой выдачи: заголовок, адрес и короткая выдержка. */
data class WebHit(val title: String, val url: String, val snippet: String)

/**
 * Поиск ссылок в интернете без ключей и регистрации.
 *
 * Два независимых входа DuckDuckGo: обычная выдача и облегчённая страница. Если один молчит,
 * второй всё равно отвечает — установленное приложение работает «из коробки».
 */
class WebSearchService(private val http: HttpClient) {

    suspend fun search(query: String, limit: Int = 8): List<WebHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val enc = q.encodeURLParameter()
        val engines = listOf(
            "https://html.duckduckgo.com/html/?q=$enc&kl=ru-ru",
            "https://lite.duckduckgo.com/lite/?q=$enc&kl=ru-ru",
        )
        val hits = coroutineScope {
            val calls = engines.map { url -> async { orNull { parseSearchPage(http.fetchText(url, BROWSER_USER_AGENT)) }.orEmpty() } }
            calls.map { it.await() }
        }
        return hits.flatten()
            .filter { it.title.isNotBlank() && it.url.isNotBlank() }
            .distinctBy { it.url }
            .take(limit)
    }

    /** Разбор страницы выдачи: одинаковые по смыслу классы у обоих входов. */
    fun parseSearchPage(html: String): List<WebHit> {
        val out = ArrayList<WebHit>()
        val anchors = Regex(
            """<a[^>]+class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val snippets = Regex(
            """<a[^>]+class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).map { Html.text(it.groupValues[1]) }.toList()
        anchors.findAll(html).forEachIndexed { i, m ->
            val url = UrlGuard.normalize(Html.text(m.groupValues[1])) ?: return@forEachIndexed
            val title = Html.text(m.groupValues[2])
            if (title.isBlank()) return@forEachIndexed
            out += WebHit(title, url, snippets.getOrElse(i) { "" })
        }
        if (out.isNotEmpty()) return out
        // Облегчённая выдача: ссылки в class='result-link', выдержки — в соседней ячейке.
        val liteLinks = Regex(
            """<a[^>]+class=['"]result-link['"][^>]*href=['"]([^'"]+)['"][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val liteSnippets = Regex(
            """<td[^>]+class=['"]result-snippet['"][^>]*>(.*?)</td>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).map { Html.text(it.groupValues[1]) }.toList()
        liteLinks.findAll(html).forEachIndexed { i, m ->
            val url = UrlGuard.normalize(Html.text(m.groupValues[1])) ?: return@forEachIndexed
            val title = Html.text(m.groupValues[2])
            if (title.isBlank()) return@forEachIndexed
            out += WebHit(title, url, liteSnippets.getOrElse(i) { "" })
        }
        return out
    }

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(TAG, "Поиск не ответил: ${e.message}")
        null
    }

    private companion object {
        const val TAG = "WebSearch"
    }
}
