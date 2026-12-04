package ai.nova.core.web

import java.net.URLDecoder

/**
 * Проверка адреса перед запросом: только http(s) и только наружу.
 *
 * Содержимое найденных страниц — недоверенные данные, поэтому поиск не должен уметь ходить
 * в localhost, во внутреннюю сеть и в служебные адреса облака (169.254.169.254 и подобные).
 */
object UrlGuard {
    private val PRIVATE_V4 = listOf(
        Regex("""^0\."""),
        Regex("""^10\."""),
        Regex("""^127\."""),
        Regex("""^169\.254\."""),
        Regex("""^192\.168\."""),
        Regex("""^172\.(?:1[6-9]|2\d|3[01])\."""),
    )
    private val PRIVATE_V6 = Regex("""^\[?(?:::1|::|f[cd][0-9a-f]{2}:|fe80:)""", RegexOption.IGNORE_CASE)
    private val LOCAL_NAMES = listOf("localhost", ".local", ".internal", ".home.arpa", "instance-data", "metadata")

    /** Адрес из выдачи: разворачиваем редирект поисковика и отбрасываем всё, что ведёт не в интернет. */
    fun normalize(raw: String): String? {
        val cleared = raw.trim().let { if (it.startsWith("//")) "https:$it" else it }.substringBefore('#')
        val decoded = unwrapRedirect(cleared) ?: cleared
        if (!decoded.startsWith("http://", true) && !decoded.startsWith("https://", true)) return null
        return decoded.takeIf { allowed(it) }
    }

    /** Можно ли по этому адресу идти за страницей. */
    fun allowed(url: String): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        val host = host(url).lowercase()
        if (host.isEmpty() || !host.contains('.')) return false
        if (LOCAL_NAMES.any { host.endsWith(it) }) return false
        return PRIVATE_V4.none { it.containsMatchIn(host) } && !PRIVATE_V6.containsMatchIn(host)
    }

    fun host(url: String): String = runCatching {
        url.substringAfter("://", url)
            .substringBefore('/')
            .substringBefore('?')
            .substringAfter('@')
            .substringBefore(':')
    }.getOrDefault("")

    /** Подпись сайта под ответом: `ru.wikipedia.org`. */
    fun site(url: String): String = host(url).removePrefix("www.").ifEmpty { "интернет" }

    /** `/l/?uddg=…` у DuckDuckGo и похожие обёртки: внутри настоящий адрес. */
    private fun unwrapRedirect(url: String): String? {
        if (!url.contains("uddg=") && !url.contains("url=")) return null
        val param = Regex("""[?&](?:uddg|url)=([^&]+)""").find(url)?.groupValues?.get(1) ?: return null
        val decoded = runCatching { URLDecoder.decode(param, "UTF-8") }.getOrNull() ?: return null
        return decoded.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }
}
