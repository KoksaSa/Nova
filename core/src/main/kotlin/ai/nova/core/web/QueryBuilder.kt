package ai.nova.core.web

import ai.nova.core.nlp.RuTokenizer

/** Поисковые фразы из вопроса человека. */
object QueryBuilder {
    /**
     * Фразы для поиска: сам вопрос без обращения и вежливости, плюс ключевые слова.
     *
     * Две разные формулировки дают разные страницы — так находятся независимые источники,
     * а не десять копий одной статьи.
     */
    fun queries(question: String, limit: Int = 2): List<String> {
        val phrase = clean(question)
        if (phrase.isEmpty()) return emptyList()
        val keywords = RuTokenizer.tokenize(phrase)
            .filter { !it.isNumber && !it.isTime && it.norm.length >= 3 && it.norm !in STOP }
            .map { it.text }
            .take(7)
            .joinToString(" ")
        val variants = listOfNotNull(phrase, keywords, wider(phrase))
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
            .take(limit)
        return if (variants.isEmpty()) listOfNotNull(phrase.takeIf { it.length >= 2 }) else variants
    }

    /**
     * Вторая формулировка того же вопроса: короткий предмет ищется иначе, чем целая фраза.
     * «квантовый компьютер» → «квантовый компьютер что это»: так находятся статьи-объяснения.
     */
    private fun wider(phrase: String): String? {
        val words = phrase.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 4) return null
        if (Regex("""(?iu)(?:что это|что такое|определение|простыми словами)""").containsMatchIn(phrase)) return null
        return "$phrase что это"
    }

    /** Вопрос → фраза для поиска: без обращения, вежливости и вопросительных оборотов. */
    fun clean(question: String): String {
        var s = question.trim()
        // «Нова, расскажи, что такое …» — снимаем обороты слоями, пока фраза не перестанет меняться.
        repeat(3) {
            val before = s
            s = PREFIX.replace(s, "").trimStart(' ', ',', ':', ';', '—', '-', '«')
            if (s == before) return@repeat
        }
        return s
            .replace(Regex("""(?iu)\s+в\s+интернете\s*$"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.', ',', '!', '?', ':', ';', '«', '»', '"')
    }

    /** Обращение, вежливость и вопросительный оборот в начале фразы. */
    private val PREFIX = Regex(
        """(?iu)^\s*(?:нова|а|и|ну|так|может|пожалуйста|мне|скажи|расскажи|подскажи|объясни|ответь|напомни|""" +
            """найди|поищи|загугли|что\s+(?:это\s+)?такое|что\s+за|кто\s+(?:это\s+)?так(?:ой|ая|ие)|кто\s+таков)[,\s]+""",
    )

    private val STOP = setOf(
        "что", "кто", "как", "какой", "какая", "какое", "какие", "каким", "чем", "где", "когда", "почему", "зачем",
        "сколько", "откуда", "куда", "это", "такое", "такой", "был", "была", "было", "были", "есть", "для", "про",
        "об", "обо", "при", "над", "под", "без", "или", "если", "ещё", "еще", "самый", "самая", "самые", "мне",
        "расскажи", "скажи", "пожалуйста", "можно", "нужно", "надо", "будет", "быть",
    )
}
