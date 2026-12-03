package ai.nova.core.web

/**
 * Список источников под ответом и его удаление из текста.
 *
 * В озвучку и в контекст модели адреса не попадают: вслух ссылка бесполезна, а в истории она
 * занимает место и путает модель. На экране — наоборот, ссылки нужны и должны нажиматься.
 */
object CitationManager {
    const val HEADER = "Источники:"

    /**
     * Блок «Источники» для экрана и истории: название — сайт — адрес.
     *
     * Показываем не больше [SHOWN] ссылок: ответ важнее списка. Остальные остаются в [WebSource] и в
     * разметке не попадают — человеку нужен короткий список, а не библиография.
     */
    fun block(sources: List<WebSource>): String {
        if (sources.isEmpty()) return ""
        return buildString {
            append(HEADER)
            sources.take(SHOWN).forEachIndexed { i, s ->
                append('\n').append(i + 1).append(". ").append(shortTitle(s.title)).append(" — ").append(s.site).append(" — ").append(s.url)
            }
        }
    }

    /** Длинные заголовки статей в списке не нужны: хватает первых слов. */
    private fun shortTitle(title: String): String {
        val t = title.trim().removeSuffix("—").trim()
        return if (t.length <= TITLE_CHARS) t else t.take(TITLE_CHARS).substringBeforeLast(' ', t.take(TITLE_CHARS)).trimEnd() + "…"
    }

    private const val SHOWN = 3
    private const val TITLE_CHARS = 48

    /** Текст без блока источников — для озвучки, истории модели и поиска по заметкам. */
    fun strip(text: String): String {
        val at = text.indexOf("\n$HEADER")
        if (at < 0) return text
        val tail = text.substring(at + 1)
        // Убираем только настоящий блок: заголовок и строки «1. …» до конца.
        val lines = tail.lines()
        val onlySources = lines.drop(1).all { it.isBlank() || Regex("""^\d+\.\s""").containsMatchIn(it.trim()) }
        return if (lines.firstOrNull()?.trim() == HEADER && onlySources) text.substring(0, at).trimEnd() else text
    }

    /** Сколько источников реально использовано (для честной фразы «нашла в нескольких источниках»). */
    fun distinctSites(sources: List<WebSource>): Int = sources.map { it.site }.distinct().size

    /**
     * Обратный разбор блока источников из сохранённого текста — для интерфейса.
     *
     * История хранит ссылки строками, чтобы их можно было открыть и через день. UI берёт их отсюда
     * и показывает списком: название, сайт и адрес.
     */
    fun parse(text: String): List<WebSource> {
        val at = text.indexOf("\n$HEADER")
        if (at < 0) return emptyList()
        return text.substring(at + 1).lines().drop(1).mapNotNull { line ->
            val m = REFERENCE.find(line.trim()) ?: return@mapNotNull null
            WebSource(
                title = m.groupValues[1].trim(),
                site = m.groupValues[2].trim(),
                url = m.groupValues[3].trim(),
                accessed = "",
                snippet = "",
            )
        }
    }

    private val REFERENCE = Regex("""^\d+\.\s(.+?)\s—\s(\S+)\s—\s(https?://\S+)$""")
}
