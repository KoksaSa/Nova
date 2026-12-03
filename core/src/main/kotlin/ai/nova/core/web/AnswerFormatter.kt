package ai.nova.core.web

/**
 * Разделение ответа на то, что видно на экране, и то, что слышно.
 *
 * Адреса читать вслух нельзя, а на экране без них ответ не проверить. Поэтому текст ответа
 * остаётся чистым, а список источников приклеивается только к тому, что показывается.
 */
object AnswerFormatter {
    /** Что видно под ответом: сам ответ и ссылки на использованные страницы. */
    fun display(answer: String, sources: List<WebSource>): String {
        val clean = CitationManager.strip(answer).trim()
        val block = CitationManager.block(sources)
        return if (block.isEmpty()) clean else clean + "\n\n" + block
    }

    /** Что слышно: ответ без адресов, но с честным упоминанием, что источники есть на экране. */
    fun spoken(answer: String, sources: List<WebSource>): String {
        val clean = CitationManager.strip(answer).trim()
        val sites = CitationManager.distinctSites(sources)
        if (sites < 2) return clean
        return "$clean Источники под ответом."
    }
}
