package ai.nova.core.web

import ai.nova.core.nlp.TextAnalysis

/** Статус проверки одного утверждения ответа. */
enum class ClaimStatus {
    /** Подтверждается одним или несколькими источниками. */
    SUPPORTED,

    /** Противоречит найденным сведениям (или рассказывает про другой предмет). */
    CONTRADICTED,

    /** Подтверждения не нашлось: это не значит, что утверждение ложно. */
    UNVERIFIED,

    /** Источники расходятся между собой: человек должен об этом знать. */
    CONFLICTING,

    /** Ответ по своим знаниям, без внешних источников — проверять не по чему. */
    LOCAL_KNOWLEDGE,
}

/**
 * Проверенное утверждение ответа.
 *
 * @param text предложение в том виде, в котором оно попадёт в ответ.
 * @param sourceNumbers номера подтвердивших источников (с единицы).
 * @param fragments фрагменты источников, на которых держится утверждение.
 */
data class Claim(
    val text: String,
    val status: ClaimStatus,
    val sourceNumbers: List<Int> = emptyList(),
    val fragments: List<String> = emptyList(),
)

/**
 * Итог проверки ответа.
 *
 * @param text что показывать и озвучивать: только подтверждённое (и спорное с пометкой).
 * @param usedSources номера источников, которые действительно подтверждают ответ.
 * @param note честная оговорка, если часть ответа пришлось убрать.
 */
data class ValidatedAnswer(
    val text: String,
    val claims: List<Claim>,
    val usedSources: List<Int>,
    val note: String? = null,
) {
    val supported: Int get() = claims.count { it.status == ClaimStatus.SUPPORTED }
    val dropped: Int get() = claims.count { it.status == ClaimStatus.UNVERIFIED || it.status == ClaimStatus.CONTRADICTED }
}

/**
 * Grounded Answer Validation: проверка ответа по найденным фактам без второй языковой модели.
 *
 * Модель пишет черновик, приложение сверяет каждое утверждение с фактами из источников:
 * совпадение основ слов, числа и даты, тема (та ли сущность). Неподтверждённое убирается,
 * спорное помечается, чужое выбрасывается. Ничего не придумывается: если подтверждений нет,
 * честнее сказать об ограничении, чем выдать догадку за факт.
 */
object ClaimValidator {
    /** Доля слов утверждения, которые нашлись в одном факте, чтобы считать его подтверждённым. */
    private const val SUPPORT = 0.35

    /** Та же щедрость к источнику целиком: пересказ своими словами тоже считается подтверждённым. */
    private const val SOURCE_SUPPORT = 0.45

    /** Мягкий порог: столько слов должно совпасть, иначе утверждение не проверяемо. */
    private const val MIN_SHARED = 2

    /** Сколько утверждений проверяем: длинный ответ всё равно сокращается. */
    private const val MAX_CLAIMS = 14

    private val SENTENCE = Regex("""(?<=[.!?…])\s+""")
    private val NUMBER = Regex("""\d+(?:[.,]\d+)?""")
    private val HEADING = Regex("""^\*\*[^*]{1,60}\*\*[.:]?$""")

    const val LIMIT_NOTE = "Часть сведений в источниках не подтвердилась — я её убрала."

    /**
     * Проверить черновик ответа по фактам.
     *
     * @param draft что написала модель.
     * @param facts факты, извлечённые из источников ([FactExtractor]).
     * @param entity предмет ответа: утверждения про другое значение названия отбрасываются.
     */
    fun validate(draft: String, facts: List<WebFact>, entity: Entity? = null): ValidatedAnswer {
        val statements = split(draft)
        if (statements.isEmpty()) return ValidatedAnswer(draft.trim(), emptyList(), emptyList())
        // Источников нет — проверять не по чему: помечаем ответ как знание модели, а не как факт.
        if (facts.isEmpty()) {
            return ValidatedAnswer(
                text = draft.trim(),
                claims = statements.map { Claim(it, ClaimStatus.LOCAL_KNOWLEDGE) },
                usedSources = emptyList(),
            )
        }
        val factStems = facts.map { it to TextAnalysis.stems(it.text).toSet() }
        // Один источник часто подтверждает мысль двумя предложениями: сверяем и с целым источником.
        val sourceStems = facts.groupBy { it.source }
            .mapValues { (_, list) -> list.flatMap { TextAnalysis.stems(it.text) }.toSet() }
        val checked = statements.take(MAX_CLAIMS).map { statement ->
            verify(statement, factStems, sourceStems, entity)
        }
        val kept = checked.filter { it.status != ClaimStatus.CONTRADICTED && it.status != ClaimStatus.UNVERIFIED }
        val removed = checked.size - kept.size
        val text = kept.joinToString("\n\n") { claim ->
            if (claim.status == ClaimStatus.CONFLICTING) claim.text + " (источники расходятся)" else claim.text
        }.trim()
        val used = kept.flatMap { it.sourceNumbers }.distinct().sorted()
        val note = when {
            removed == 0 -> null
            text.isEmpty() -> LIMIT_NOTE
            // Убрали почти всё — предупреждаем, что ответ неполный.
            removed >= checked.size - 1 -> LIMIT_NOTE
            else -> null
        }
        return ValidatedAnswer(text, checked, used, note)
    }

    /** Одно утверждение против всех фактов. */
    private fun verify(
        statement: String,
        facts: List<Pair<WebFact, Set<String>>>,
        sourceStems: Map<Int, Set<String>>,
        entity: Entity?,
    ): Claim {
        // Заголовок раздела («**Внешний вид.**») — разметка, а не утверждение.
        if (HEADING.matches(statement)) return Claim(statement, ClaimStatus.SUPPORTED)
        if (entity != null && foreign(statement, entity)) return Claim(statement, ClaimStatus.CONTRADICTED)
        val stems = TextAnalysis.stems(statement).toSet()
        if (stems.isEmpty()) return Claim(statement, ClaimStatus.LOCAL_KNOWLEDGE)
        // Название, которого нет ни в одном источнике, — придумка: «книга "Новые горизонты" Дональда
        // Тейлора» звучит уверенно, но такой книги не существует. Такой пункт убираем целиком.
        val invented = inventedName(statement, facts)
        if (invented != null) return Claim(statement, ClaimStatus.CONTRADICTED)
        val scored = facts.map { (fact, factStems) ->
            val shared = stems.count { it in factStems }
            Triple(fact, shared.toDouble() / stems.size, shared)
        }.sortedByDescending { it.second }
        val (bestFact, bestScore, bestShared) = scored.firstOrNull()
            ?: return Claim(statement, ClaimStatus.LOCAL_KNOWLEDGE)
        // Та же мысль, но словами модели: часть слов могла найтись в соседнем предложении того же источника.
        val fromSource = sourceStems[bestFact.source].orEmpty()
        val sourceShared = stems.count { it in fromSource }
        val sourceScore = sourceShared.toDouble() / stems.size
        val claimNumbers = numbers(statement)
        val bestNumbers = numbers(bestFact.text)
        // Числа и даты сверяем отдельно: «в 1950 году» и «в 1930 году» — разные утверждения.
        val wrongNumber = claimNumbers.any { n -> bestNumbers.none { it == n } && bestScore >= 0.35 }
        if (bestScore >= SUPPORT && bestShared >= MIN_SHARED && !wrongNumber) {
            // Тот же предмет, но числа расходятся у двух источников — показываем оба мнения.
            val conflict = claimNumbers.isNotEmpty() && scored.drop(1).any { (fact, score) ->
                score >= 0.35 && numbers(fact.text).isNotEmpty() && numbers(fact.text).none { it in claimNumbers }
            }
            val sources = scored.filter { it.second >= SUPPORT }.map { it.first.source }.distinct().sorted()
            return Claim(
                statement,
                if (conflict) ClaimStatus.CONFLICTING else ClaimStatus.SUPPORTED,
                sources.ifEmpty { listOf(bestFact.source) },
                listOf(bestFact.text),
            )
        }
        // Тема верная, а числа не совпали с источником — это прямое противоречие, а не пробел.
        if (wrongNumber) return Claim(statement, ClaimStatus.CONTRADICTED, listOf(bestFact.source), listOf(bestFact.text))
        // Источник целиком поддерживает формулировку: слов совпало достаточно много.
        if (sourceScore >= SOURCE_SUPPORT && sourceShared >= MIN_SHARED + 1) {
            return Claim(statement, ClaimStatus.SUPPORTED, listOf(bestFact.source), listOf(bestFact.text))
        }
        return Claim(statement, ClaimStatus.UNVERIFIED)
    }

    /**
     * Название, которого нет в источниках (null — все названия на месте).
     *
     * Считаем названиями слова с большой буквы не в начале фразы и текст в кавычках: книги, фильмы,
     * приманки, легионы. Модель любит подставлять правдоподобные имена к реальным фактам, и именно
     * они выдают выдумку.
     */
    private fun inventedName(statement: String, facts: List<Pair<WebFact, Set<String>>>): String? {
        val names = namesIn(statement)
        if (names.isEmpty()) return null
        val source = facts.joinToString(" ") { it.first.text }.lowercase().replace('ё', 'е')
        val sourceStems = TextAnalysis.stems(source).toSet()
        val known = names.any { name ->
            val n = name.lowercase().replace('ё', 'е')
            source.contains(n) || TextAnalysis.stems(n).any { it in sourceStems }
        }
        return if (known) null else names.first()
    }

    /** Названия из утверждения: кавычки и слова с большой буквы, кроме первого слова фразы. */
    private fun namesIn(statement: String): List<String> {
        val out = LinkedHashSet<String>()
        QUOTED.findAll(statement).forEach { m -> m.groupValues[1].trim().takeIf { it.length >= 3 }?.let { out += it } }
        val body = statement.trimStart('•', '*', '-', ' ', '\n')
        val words = CAPITAL.findAll(body).map { it.value }.toList()
        // Первое слово фразы почти всегда с большой буквы просто потому, что оно первое.
        words.drop(1).filter { it.length >= 3 }.forEach { out += it }
        return out.filterNot { it.lowercase() in STOP_NAMES }.toList()
    }

    private val QUOTED = Regex("""[«"“]([^»"”]{3,60})[»"”]""")
    private val CAPITAL = Regex("""(?<![\p{L}])\p{Lu}[\p{Ll}]{2,}""")

    /** Слова с большой буквы, которые названием не являются. */
    private val STOP_NAMES = setOf(
        "нова", "источники", "источник", "википедия", "материалы", "итак", "например", "возможно", "кстати",
    )

    /** Утверждение про другое значение того же названия: спросили про птицу — рассказ про сериал. */
    private fun foreign(statement: String, entity: Entity): Boolean {
        if (entity.kind == EntityKind.UNKNOWN) return false
        val text = TextAnalysis.normalize(statement)
        val own = entity.kind.markers.count { text.contains(it) }
        if (entity.kind.fiction) {
            // Про сериал ответ не должен уходить в биологию.
            val alien = EntityKind.entries.filter { !it.fiction && it != EntityKind.SUBJECT && it != EntityKind.UNKNOWN }
                .flatMap { it.markers }
                .count { text.contains(it) }
            return alien > own && alien >= 2
        }
        val alien = EntityKind.entries.filter { it.fiction }.flatMap { it.markers }.count { text.contains(it) }
        return alien >= 2 && alien > own
    }

    /** Утверждения черновика: по предложениям, с сохранением строк-разделов. */
    private fun split(draft: String): List<String> {
        val out = ArrayList<String>()
        for (line in draft.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (HEADING.matches(trimmed)) {
                out += trimmed
                continue
            }
            for (sentence in SENTENCE.split(trimmed)) {
                val text = sentence.trim()
                if (text.length >= 12) out += text
            }
            if (out.size >= MAX_CLAIMS + 4) break
        }
        return out
    }

    private fun numbers(text: String): List<String> =
        NUMBER.findAll(text).map { it.value.replace(',', '.').trimEnd('.') }.filter { it.isNotEmpty() }.toList()
}
