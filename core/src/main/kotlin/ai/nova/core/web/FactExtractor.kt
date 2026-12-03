package ai.nova.core.web

/**
 * Извлечённый из источника факт: одно предложение и номер страницы, откуда оно взято.
 *
 * Храним только фрагменты, а не целые страницы: память телефона дорога, а для проверки ответа
 * достаточно предложений и их источника.
 */
data class WebFact(
    /** Номер источника (с единицы) — по нему в ответе ставится ссылка. */
    val source: Int,
    val text: String,
    val site: String,
    val url: String,
)

/**
 * Факты из найденных страниц — основа проверки ответа.
 *
 * Никакой второй модели: предложения вырезаются из уже прочитанных фрагментов, дубликаты
 * выбрасываются. Объём ограничен, чтобы проверка не съела память и время.
 */
object FactExtractor {
    /** Сколько фактов проверяем: больше горстки всё равно не подтвердить. */
    private const val MAX_FACTS = 60

    /** Одно предложение длиннее — уже не факт, а абзац: режем по границе предложения. */
    private const val MAX_FACT_CHARS = 240

    /** Предложения короче не несут факта («Читать далее», «Фото: …»). */
    private const val MIN_FACT_CHARS = 25

    private val SENTENCE = Regex("""(?<=[.!?…])\s+""")

    /** Факты из списка источников; номера источников — с единицы, как в ответе. */
    fun extract(sources: List<WebSource>): List<WebFact> {
        if (sources.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<WebFact>()
        for ((index, source) in sources.withIndex()) {
            val sentences = SENTENCE.split(source.snippet.replace('\n', ' '))
            for (raw in sentences) {
                val text = raw.trim().trimStart('-', '•', '*', '—', ' ')
                if (text.length < MIN_FACT_CHARS) continue
                // Режем только длинное предложение: раньше у каждого факта терялось последнее слово,
                // и проверка не находила в источнике то, что в нём есть.
                val cut = if (text.length <= MAX_FACT_CHARS) text
                else text.take(MAX_FACT_CHARS).substringBeforeLast(' ').trim()
                val fact = clean(cut)
                if (fact.length < MIN_FACT_CHARS) continue
                if (!seen.add(key(fact))) continue
                out += WebFact(index + 1, fact, source.site, source.url)
                if (out.size >= MAX_FACTS) return out
            }
        }
        return out
    }

    /**
     * Предложение в том виде, в котором его не стыдно показать.
     *
     * Фрагменты страниц приходят обрезанными посреди слова («императорская власть никог»),
     * с пробелом перед запятой и висящими кавычками. Такой хвост модель потом повторяет
     * в ответе, и ответ выглядит сломанным.
     */
    fun clean(text: String): String {
        var out = text.trim()
            .replace(Regex("""\s+([,.;:!?])"""), "$1")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        if (out.isEmpty()) return out
        // Обрыв посреди фразы: отступаем к последней запятой и закрываем предложение.
        if (!out.last().isTerminal()) {
            val comma = out.lastIndexOf(", ")
            if (comma >= MIN_FACT_CHARS) out = out.take(comma) + "."
            else out = out.trimEnd(' ', ',', '-', '—', ':', ';') + "."
        }
        return out
    }

    private fun Char.isTerminal() = this in ".!?…»\")"

    /** Ключ для дубликатов: основы слов без регистра и знаков. */
    private fun key(text: String): String =
        ai.nova.core.nlp.TextAnalysis.stems(text).take(12).joinToString(" ")
}
