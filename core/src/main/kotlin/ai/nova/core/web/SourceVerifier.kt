package ai.nova.core.web

/**
 * Отбор ссылок из выдачи: только настоящие независимые источники.
 *
 * Три страницы одного сайта — не три источника. Поэтому у каждого сайта берём не больше двух
 * адресов, а служебные и заведомо бесполезные страницы выбрасываем до загрузки.
 */
object SourceVerifier {
    /** Сайты, на которых нет текста для ответа: логины, каталоги картинок, трекеры. */
    private val UNUSABLE = listOf(
        "facebook.com", "instagram.com", "tiktok.com", "twitter.com", "x.com", "vk.com",
        "pinterest.", "youtube.com", "rutube.ru", "avito.ru", "wildberries.ru", "ozon.ru",
        "mail.ru", "yandex.ru/images", "google.com/search", "doubleclick.net",
    )
    /** Первоисточники и справочники: при равной релевантности они выше. */
    private val TRUSTED = listOf(
        "wikipedia.org", "britannica.com", "who.int", "un.org", "nasa.gov", "roscosmos.ru",
        ".gov", ".edu", "ria.ru", "tass.ru", "interfax.ru", "bbc.com", "reuters.com", "kommersant.ru",
    )
    private val JUNK_TITLE = Regex("""(?iu)^(?:главная|войти|подписаться|реклама|меню|ещё|еще)$""")

    /** Сколько ссылок одного сайта допускаем: два адреса — уже разные страницы, но не «несколько источников». */
    private const val PER_SITE = 2

    /** Оставить то, что можно честно открыть и прочитать. */
    fun keep(hits: List<WebHit>, max: Int = 6): List<WebHit> {
        val perSite = HashMap<String, Int>()
        return hits.asSequence()
            .filter { it.title.isNotBlank() && !JUNK_TITLE.matches(it.title.trim()) }
            .filter { UrlGuard.allowed(it.url) }
            .filter { hit -> UNUSABLE.none { hit.url.lowercase().contains(it) } }
            .filter { hit ->
                val site = UrlGuard.site(hit.url)
                val used = perSite[site] ?: 0
                if (used >= PER_SITE) false else {
                    perSite[site] = used + 1
                    true
                }
            }
            .distinctBy { it.url.substringBefore('#').trimEnd('/') }
            .sortedByDescending { weight(it) }
            .take(max)
            .toList()
    }

    /** Вес источника: доверенные домены важнее, длинная выдержка полезнее пустой. */
    private fun weight(hit: WebHit): Int =
        (if (TRUSTED.any { hit.url.contains(it) }) 2 else 0) + (if (hit.snippet.length > 80) 1 else 0)
}
