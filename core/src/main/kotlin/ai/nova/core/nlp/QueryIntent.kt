package ai.nova.core.nlp

/**
 * Что именно человек хочет узнать.
 *
 * Тема вопроса и намерение — разные вещи: «что такое Windows», «какая последняя версия Windows»
 * и «когда вышла Windows 11» спрашивают об одном, но ответы нужны совершенно разные. Пока намерение
 * не определено, любая модель отвечает общей справкой по теме — это и раздражает в голосовых помощниках.
 */
enum class AnswerShape {
    /** «Что такое…», «что значит…» — объяснение понятия. */
    DEFINITION,

    /** «Какая версия / какой процессор» — конкретная характеристика или название. */
    VALUE,

    /** «Когда вышла…» — дата или период. */
    DATE,

    /** «Где находится…» — место. */
    PLACE,

    /** «Кто такой / кто создал…» — личность, персонаж, организация. */
    PERSON,

    /** «Почему…» — причина. */
    CAUSE,

    /** «Как установить / как работает…» — способ, шаги, механизм. */
    METHOD,

    /** «Сколько…» — число, размер, цена. */
    AMOUNT,

    /** «Чем X отличается от Y», «что лучше» — сравнение. */
    COMPARISON,

    /** «Перечисли», «какие бывают» — список. */
    LIST,

    /** «Правда ли», «X поддерживает Y?» — да или нет. */
    CONFIRM,

    /** «Расскажи подробно», «опиши» — развёрнутый разбор. */
    OVERVIEW,

    /** Ничего не распознали: отвечаем как обычно. */
    OTHER,
    ;

    /** Нужен ли ответ по разделам справки: он уместен только у рассказа о предмете. */
    val wantsSections: Boolean
        get() = this == DEFINITION || this == OVERVIEW || this == OTHER

    /**
     * Спрашивают ли конкретный факт, который устаревает.
     *
     * Для «последняя версия» и «сколько сейчас стоит» поиск нужен сразу. А «что ты сейчас делаешь»
     * или «как дела» — это разговор, и ходить за ним в интернет незачем.
     */
    val asksForFact: Boolean
        get() = this != DEFINITION && this != OVERVIEW && this != OTHER
}

/**
 * Итог понимания вопроса: форма ответа, свежесть данных и связь с прошлой репликой.
 *
 * @param shape что именно просят.
 * @param fresh нужны данные, которые устаревают: «последняя», «сейчас», «актуальная».
 * @param fromContext вопрос продолжает прошлую тему: «а какая у неё последняя версия».
 * @param asked как назвать запрошенное в подсказке модели («последняя версия»).
 */
data class QueryIntent(
    val shape: AnswerShape,
    val fresh: Boolean = false,
    val fromContext: Boolean = false,
    val asked: String = "",
) {
    /** Нужен ли ответ по разделам справки. */
    val wantsSections: Boolean get() = shape.wantsSections

    /** Короткая инструкция модели: что именно от неё ждут в этот раз. */
    val instruction: String
        get() {
            val main = when (shape) {
                AnswerShape.DEFINITION ->
                    "Дай определение: что это и зачем нужно, 2–3 предложения. Без истории, версий, дат и общих статей."
                AnswerShape.VALUE ->
                    "Ответь сразу значением: назови конкретную версию, модель или характеристику в первом предложении. " +
                        "Не объясняй, что это такое, если не спросили."
                AnswerShape.DATE ->
                    "Ответь датой: в первом предложении — число и год. Дальше не больше одного уточнения, без истории."
                AnswerShape.PLACE ->
                    "Назови место в первом предложении: город, страну, адрес или ссылку. Без описания предмета."
                AnswerShape.PERSON ->
                    "Назови, кто это, и его роль в первом предложении. Без общей статьи и лишней биографии."
                AnswerShape.CAUSE ->
                    "Объясни причину и механизм. Не пересказывай, что это такое."
                AnswerShape.METHOD ->
                    "Объясни способ: 2–4 шага по порядку или принцип работы. Без истории вопроса."
                AnswerShape.AMOUNT ->
                    "Начни с числа и единицы измерения, потом короткое пояснение, если оно нужно."
                AnswerShape.COMPARISON ->
                    "Сравни только названные объекты по 2–3 критериям. Не рассказывай историю каждого отдельно."
                AnswerShape.LIST ->
                    "Дай список пунктами: каждый пункт — несколько слов, без вступления и общего определения."
                AnswerShape.CONFIRM ->
                    "Начни с «Да», «Нет» или «Частично», затем одно предложение объяснения."
                AnswerShape.OVERVIEW ->
                    "Расскажи подробно и по разделам: определение, затем 2–3 коротких раздела по теме."
                AnswerShape.OTHER ->
                    "Ответь по существу вопроса, без вступления и без общей статьи по теме."
            }
            val freshness = if (fresh) " Нужны свежие данные: если не знаешь точно — честно скажи об этом." else ""
            val context = if (fromContext) " Вопрос продолжает прошлую тему — не объясняй предмет заново." else ""
            return main + freshness + context
        }
}

/**
 * Определение намерения без второй языковой модели.
 *
 * Правила, а не классификатор: слов-подсказок в русском вопросе немного, зато они устойчивы
 * к падежам, порядку слов и ошибкам распознавания речи. Сравнение идёт по началу слова
 * («последн» ловит «последняя», «последнюю», «последние») и по близости основ — «кагда» всё равно «когда».
 */
object IntentResolver {
    /** Вопрос продолжает прошлую тему: «а какая у неё версия», «а почему он предал». */
    private val CONTINUATION = Regex(
        """(?:^|\s)(?:у\s+(?:нее|него|нем)|нее|ее|его|этого|этот|эта|это|такой|такая|там|о\s+нем|о\s+ней|""" +
            """он|она|они|оно)(?:\s|$|[,.?!])""",
    )

    fun of(question: String, previousName: String? = null): QueryIntent {
        val text = RuTokenizer.normalize(question).trim()
        if (text.isEmpty()) return QueryIntent(AnswerShape.OTHER)
        val w = Words(text)
        val fresh = w.has("последн", "новейш", "актуальн", "текущ") ||
            w.exact("сейчас") || text.contains("на данный момент") || text.contains("самое новое")
        val fromContext = previousName != null && CONTINUATION.containsMatchIn(text)
        val shape = shapeOf(text, w)
        val asked = askedOf(text, w, shape)
        return QueryIntent(shape, fresh, fromContext, asked)
    }

    private fun shapeOf(text: String, w: Words): AnswerShape = when {
        // «Чем Windows 10 отличается от Windows 11», «что лучше, X или Y», «в чём разница».
        w.has("сравн", "разниц", "отлича") -> AnswerShape.COMPARISON
        w.has("лучше", "хуже", "предпочтительн") && w.exact("или") -> AnswerShape.COMPARISON
        // «Правда ли», «поддерживает ли», «работает ли».
        w.exact("ли") -> AnswerShape.CONFIRM
        w.has("когда", "дата", "дату") || w.all("какого", "года") || w.all("в", "каком", "году") ->
            AnswerShape.DATE
        w.has("сколько", "скока") || w.all("какова", "цена") || w.all("какой", "объем") ||
            w.all("какого", "размера") -> AnswerShape.AMOUNT
        w.has("где", "куда", "откуда") || w.all("в", "каком", "городе") || w.all("в", "какой", "стране") ->
            AnswerShape.PLACE
        (w.has("кто", "кем")) && (w.has("такой", "такая", "такие", "это") ||
            w.has("созда", "основа", "придума", "изобре", "напис", "снял", "постро", "род", "играет", "был")) ->
            AnswerShape.PERSON
        w.has("почему", "отчего", "зачем") || w.all("по", "какой", "причин") || w.all("из", "за", "чего") ->
            AnswerShape.CAUSE
        // «Как установить», но не «как называется»: там нужен не способ, а название.
        w.has("как") && !w.has("называ", "зовут") -> AnswerShape.METHOD
        w.all("каким", "образом") || w.has("инструкция", "пошагов") -> AnswerShape.METHOD
        w.all("что", "такое") || w.all("что", "это") || w.has("определение") ||
            w.all("что", "значит") || w.all("что", "означа") || w.all("что", "представляет") -> AnswerShape.DEFINITION
        w.has("перечисли", "перечень", "список") || w.all("назови", "все") ||
            w.exact("какие", "каких", "какими", "каковы") -> AnswerShape.LIST
        w.has("какой", "какая", "какое", "какую", "каком", "каким", "каков", "какова") ||
            w.has("назови", "называ") -> AnswerShape.VALUE
        // «Что сейчас самое новое из Windows?» — тот же вопрос о версии, но без слова «какой».
        w.has("самый", "самая", "самое", "самые") && w.has("ново", "новейш", "свеж", "актуальн") -> AnswerShape.VALUE
        // Утверждение с вопросом на конце: «Windows 11 поддерживает Android-приложения?»
        text.endsWith("?") && w.has("поддержива", "совместим", "умеет", "может", "является", "работает") ->
            AnswerShape.CONFIRM
        w.has("расскажи", "поведай", "опиши", "объясни", "подробн", "обзор", "история", "историю") ->
            AnswerShape.OVERVIEW
        else -> AnswerShape.OTHER
    }

    /** Как назвать запрошенное — только для подсказки модели, поэтому коротко и без разбора на части речи. */
    private fun askedOf(text: String, w: Words, shape: AnswerShape): String = when (shape) {
        AnswerShape.VALUE -> w.after("какой", "какая", "какое", "какую", "каком", "каким") ?: text
        AnswerShape.DATE -> "дата"
        AnswerShape.AMOUNT -> "число"
        AnswerShape.PLACE -> "место"
        AnswerShape.PERSON -> "кто это"
        AnswerShape.CONFIRM -> "да или нет"
        else -> text
    }

    /** Слова вопроса. Основа сравнения — начало слова, для коротких слов — точное совпадение. */
    private class Words(text: String) {
        val list: List<String> = Regex("""[\p{L}\d]+""").findAll(text).map { it.value }.toList()

        /** Слово с любым окончанием: «последн» → «последняя», «последнюю». */
        fun has(vararg forms: String): Boolean = list.any { word -> forms.any { matches(word, it) } }

        /** Слово целиком: «ли» не должно срабатывать на «лицензии», «как» — на «какой». */
        fun exact(vararg forms: String): Boolean = list.any { it in forms }

        /** Все слова по отдельности: порядок не важен, падежи не мешают. */
        fun all(vararg forms: String): Boolean = forms.all { has(it) }

        fun after(vararg forms: String): String? {
            val at = list.indexOfFirst { word -> forms.any { matches(word, it) } }
            if (at < 0 || at + 1 >= list.size) return null
            return list.drop(at + 1).take(3).joinToString(" ").takeIf { it.isNotBlank() }
        }

        private fun matches(word: String, form: String): Boolean {
            if (word == form) return true
            if (form.length >= 4 && word.startsWith(form)) return true
            // Ошибки распознавания: «кагда» вместо «когда», «сколко» вместо «сколько».
            // Одна буква разницы и та же первая буква — иначе «какая» превратится в «какие».
            if (word.length < 5 || form.length < 5) return false
            return word.first() == form.first() && TextAnalysis.levenshtein(word, form) <= 1
        }
    }
}
