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

    /**
     * Что слышно: только ответ. Список источников вслух не читается — вместо него одна короткая фраза,
     * что источники собраны и лежат ниже. Длинная библиография вслух утомляет и мешает ответу.
     */
    fun spoken(answer: String, sources: List<WebSource>): String {
        val clean = CitationManager.strip(answer).trim()
        if (sources.isEmpty()) return clean
        return "$clean $SOURCES_SAID"
    }

    /** Одна и та же фраза про источники: её слышно вместо списка ссылок. */
    const val SOURCES_SAID = "Собрала источники и приложила их ниже."
}
