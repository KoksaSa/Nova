package ai.nova.core.web

/**
 * Достаёт из страницы её смысл: убирает меню, скрипты, рекламу и подвалы, оставляя абзацы текста.
 *
 * Модели нужен короткий связный отрывок, а не мегабайт разметки: контекст маленькой модели
 * ограничен, и мусор в нём ухудшает ответ сильнее, чем помогает объём.
 */
object ContentExtractor {
    /** Служебные блоки: их содержимое — не текст статьи. */
    private val DROP_BLOCKS = Regex(
        """<(script|style|noscript|iframe|svg|form|header|footer|nav|aside|figure|template)\b.*?</\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    /** Пустые картинки, ссылки-кнопки и прочие «иконки» — в HTML они уже не нужны. */
    private val SELF_CLOSING = Regex("""<(?:img|br|hr|wbr|source|track|meta|link|input)\b[^>]*>""", RegexOption.IGNORE_CASE)
    /** Куски, которые к сути вопроса не относятся. */
    private val NOISE = Regex(
        """(?iu)(cookie|куки|политик\w+ конфиденциальности|подпис\w+ на рассылку|реклама|наши партнёры|""" +
            """все права защищены|©|читайте также|смотрите также|поделиться|комментари\w+|войти|регистрац\w+|""" +
            """javascript|разрешить уведомления|мы используем файлы)""",
    )
    private val SENTENCE_END = Regex("""[.!?…](?=\s|$)""")

    /**
     * Основной текст страницы: сначала крупные абзацы, потом остальное — до [limit] символов.
     */
    fun text(html: String, limit: Int = MAX_CHARS): String {
        if (html.isBlank()) return ""
        val cleaned = SELF_CLOSING.replace(DROP_BLOCKS.replace(html, " "), " ")
        val paragraphs = Regex("""<(?:p|div|li|h1|h2|h3|blockquote|article|section)\b[^>]*>(.*?)</(?:p|div|li|h1|h2|h3|blockquote|article|section)>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(cleaned)
            .map { Html.text(it.groupValues[1]) }
            .filter { it.length >= MIN_PARAGRAPH }
            .filterNot { NOISE.containsMatchIn(it) }
            .toList()
        val body = if (paragraphs.isNotEmpty()) paragraphs.joinToString("\n") else Html.text(cleaned)
        return trimToSentences(body, limit)
    }

    /** Дата публикации из разметки: `<meta property="article:published_time" content="…">`. */
    fun published(html: String): String? = Regex(
        """(?i)<meta[^>]+(?:property|name|itemprop)=["'](?:article:published_time|datePublished|og:updated_time|pubdate)["'][^>]+content=["']([^"']{4,40})["']""",
    ).find(html)?.groupValues?.get(1)?.take(10)
        ?: Regex("""(?i)<time[^>]+datetime=["']([^"']{4,40})["']""").find(html)?.groupValues?.get(1)?.take(10)

    /** Обрезка по границе предложения: ответ не должен начинаться или кончаться полусловом. */
    fun trimToSentences(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val head = text.take(limit)
        val cut = SENTENCE_END.findAll(head).lastOrNull()?.range?.last ?: head.lastIndexOf(' ')
        return if (cut > limit / 3) head.take(cut + 1).trim() else head.trim()
    }

    private const val MAX_CHARS = 1400
    /** Совсем короткие строки — это подписи к кнопкам, а не текст. */
    private const val MIN_PARAGRAPH = 60
}
