package ai.nova.core.web

/** Разбор HTML без тяжёлых библиотек: теги, сущности, лишние пробелы. */
object Html {
    private val TAGS = Regex("""<[^>]*>""")
    private val SPACES = Regex("""[\s\u00a0\u200b]+""")
    private val ENTITIES = mapOf(
        "nbsp" to " ", "amp" to "&", "quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">",
        "laquo" to "«", "raquo" to "»", "mdash" to "—", "ndash" to "–", "hellip" to "…",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "middot" to "·",
        "deg" to "°", "plusmn" to "±", "times" to "×", "euro" to "€", "pound" to "£",
    )

    /** Видимый текст фрагмента: без тегов, сущностей и повторных пробелов. */
    fun text(fragment: String): String = decode(fragment.replace(TAGS, " ")).let { SPACES.replace(it, " ").trim() }

    /** Сущности и числовые коды — в обычные символы. */
    fun decode(text: String): String {
        if (!text.contains('&')) return text
        return Regex("""&(#\d{1,6}|#x[0-9a-fA-F]{1,5}|[a-zA-Z]{2,8});""").replace(text) { m ->
            val body = m.groupValues[1]
            when {
                body.startsWith("#x") || body.startsWith("#X") ->
                    body.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                body.startsWith("#") -> body.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                else -> ENTITIES[body.lowercase()] ?: m.value
            }
        }
    }
}
