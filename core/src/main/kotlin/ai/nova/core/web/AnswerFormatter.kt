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
        val clean = structure(tidy(answer))
        val block = CitationManager.block(sources)
        return if (block.isEmpty()) clean else clean + "\n\n" + block
    }

    /**
     * Ответ по разделам, как в хорошей справке: определение отдельной строкой, дальше абзацы
     * по два предложения. Маленькая модель пишет одну длинную простыню — глазами её читать тяжело.
     * Разметка, которую модель расставила сама, не трогаем.
     */
    fun structure(text: String): String {
        if (text.isBlank() || text.contains("**") || text.contains('\n')) return text
        val sentences = SENTENCE.split(text).map { it.trim() }.filter { it.isNotEmpty() }
        if (sentences.size < 3) return text
        val head = boldTerm(sentences.first())
        val rest = sentences.drop(1).chunked(2).joinToString("\n\n") { it.joinToString(" ") }
        return "$head\n\n$rest"
    }

    /** «Зимородок – это птица…» → «**Зимородок** – это птица…»: термин в начале ответа видно сразу. */
    private fun boldTerm(sentence: String): String {
        val dash = TERM_DASH.find(sentence) ?: return sentence
        val raw = dash.groupValues[1]
        val term = raw.trim()
        if (term.isEmpty() || term.length > 40 || term.split(' ').size > 3) return sentence
        return "**$term**" + sentence.removePrefix(raw)
    }

    /** «Согласно материалам, зимородок…» / «По материалам …» — слово в слово из промпта, человеку не нужно. */
    private val MATERIALS_TAIL = Regex("""(?iu)(?:^|(?<=[.!?]\s))(?:согласно|по)\s+материалам\s*[,:]?\s*""")
    private val TERM_DASH = Regex("""^([^—–]{2,40}?)\s*[—–]\s""")

    /**
     * Что слышно: только ответ. Список источников вслух не читается — вместо него одна короткая фраза,
     * что источники собраны и лежат ниже. Длинная библиография вслух утомляет и мешает ответу.
     */
    fun spoken(answer: String, sources: List<WebSource>): String {
        val clean = tidy(answer)
        if (sources.isEmpty()) return clean
        return "$clean $SOURCES_SAID"
    }

    /**
     * Убирает то, из-за чего ответ выглядит повтором: ссылки, которые модель придумала сама
     * (настоящие ссылки приложение покажет ниже), и повторяющиеся предложения.
     */
    fun tidy(answer: String): String {
        var text = CitationManager.strip(answer).trim()
        if (text.isEmpty()) return text
        text = MD_LINK.replace(text, "$1").replace(BROKEN_LINK, "$1")
        // Строка целиком про ссылку («Вот ссылки: https://…») не нужна: список источников приложим ниже.
        text = text.lineSequence()
            .filterNot { line -> URL.containsMatchIn(line) && line.trim().length < 200 || LINK_LINE.containsMatchIn(line) }
            .joinToString("\n")
        // «Согласно материалам, …» — служебная фраза для человека звучит как робот.
        text = text.replace(MATERIALS_TAIL, "")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .replace(Regex("""\n{3,}"""), "\n\n")
        // «…к солнцу. Вот ссылки на информацию:» — та же фраза, но внутри абзаца.
        text = text.lineSequence().joinToString("\n") { line ->
            if (line.isBlank()) line
            else SENTENCE.split(line).filterNot { LINK_ONLY.containsMatchIn(it) }.joinToString(" ").trim()
        }
        return dedupe(text).trim()
    }

    /** Одинаковые предложения и строки остаются один раз: маленькая модель любит повторяться. */
    private fun dedupe(text: String): String {
        val seen = HashSet<String>()
        return text.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) return@joinToString line
            val sentences = SENTENCE.split(line).filter { it.isNotBlank() }
            // Строка целиком из повторов исчезает: иначе она вернётся как «сказано дважды».
            sentences.filter { sentence -> keep(sentence, seen) }.joinToString(" ")
        }.replace(Regex("""\n{3,}"""), "\n\n")
    }

    /** Решаем, новое ли предложение: ключ — буквы и цифры без регистра и знаков. */
    private fun keep(sentence: String, seen: MutableSet<String>): Boolean {
        val key = sentence.lowercase().replace(Regex("""[^\p{L}\p{N} ]"""), "").replace(Regex("""\s+"""), " ").trim()
        if (key.length < 15) return true
        return seen.add(key)
    }

    /**
     * «Вот ссылки на информацию:» без самих ссылок — пустая строка, её тоже убираем.
     *
     * Вместо `\b` стоит явная проверка «дальше не буква»: в Java `\b` знает только латиницу
     * и на кириллице не срабатывает вовсе, из-за чего такие фразы оставались в ответе.
     */
    private val LINK_LINE = Regex("""(?iu)^\s*(?:вот\s+|здесь\s+)?(?:ссылки|источники|литература|подробнее)(?![\p{L}\p{N}]).*[:：]?\s*$""")
    /** Та же фраза внутри абзаца: одно предложение, и в нём нет ничего, кроме ссылок. */
    private val LINK_ONLY = Regex("""(?iu)^\s*(?:вот\s+|здесь\s+)?(?:ссылки|источники|литература|подробнее)(?![\p{L}\p{N}])[^.!?]{0,60}[:：]?\s*$""")
    private val MD_LINK = Regex("""\[([^\]]+)]\((?:https?://)?[^)\s]+(?:\)|$)""")
    /** Ссылка с пробелом внутри скобок — модель так тоже пишет: «[зимородок]( зимородок)». */
    private val BROKEN_LINK = Regex("""\[([^\]]+)]\(\s*[^)]*\)""")
    private val URL = Regex("""https?://\S+""")
    private val SENTENCE = Regex("""(?<=[.!?…])\s+""")

    /** Одна и та же фраза про источники: её слышно вместо списка ссылок. */
    const val SOURCES_SAID = "Собрала источники и приложила их ниже."
}
