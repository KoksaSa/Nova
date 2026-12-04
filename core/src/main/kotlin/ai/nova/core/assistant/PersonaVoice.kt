package ai.nova.core.assistant

/**
 * Характер в готовых ответах: подтверждения команд, отчёты навыков, «не поняла».
 *
 * Модель говорит своим голосом из системного промпта, но большинство фраз человек слышит не от модели:
 * «Записала расход», «Напомню в 20:00», «Не поняла» собирает код. Из-за этого все три характера звучали
 * одинаково. Здесь та же мысль произносится по-разному: деловая выбрасывает «я записала» и говорит
 * предметом, шутливая начинает с обращения, заботливая извиняется и смягчает.
 *
 * Правила нарочно механические и осторожные: меняется только обёртка (обращение, пунктуация, ведущее
 * слово), факты, числа и названия остаются нетронутыми.
 */
object PersonaVoice {

    /** Что важно знать про ответ, чтобы не испортить его характером. */
    data class Flags(
        val changedData: Boolean = false,
        val sensitive: Boolean = false,
        val awaitingAnswer: Boolean = false,
        val awaitingConfirmation: Boolean = false,
        val speakLanguage: String? = null,
    ) {
        /** Ответ — это ждём выбора: тут не до шуток и не до приписок. */
        val waiting: Boolean get() = awaitingAnswer || awaitingConfirmation
    }

    fun apply(text: String, persona: Persona, seed: Long, flags: Flags): String {
        if (text.isBlank() || flags.sensitive) return text
        val voiced = when (persona) {
            Persona.CARING -> caring(text)
            Persona.BUSINESS -> business(text)
            Persona.PLAYFUL -> playful(text, seed, flags)
        }
        return capabilityTail(menuTail(voiced, persona), persona)
    }

    /**
     * Хвост ответа по категории: у деловой — только где примеры, у шутливой — приглашение спросить ещё.
     * Сама категория и её содержание одинаковы: от характера меняются слова вокруг, а не факты.
     */
    private fun capabilityTail(text: String, persona: Persona): String {
        if (!text.contains(Capabilities.TAIL)) return text
        val tail = when (persona) {
            Persona.CARING -> Capabilities.TAIL
            Persona.BUSINESS -> "Примеры — в настройках, раздел «Что умеет Нова»."
            Persona.PLAYFUL -> "Примеры команд — в настройках, в разделе «Что умеет Нова». Спросите про другое — расскажу с радостью!"
        }
        return text.replace(Capabilities.TAIL, tail)
    }

    /**
     * Вопрос в конце списка возможностей — самое слышимое место в ответе: по нему и понятно, с кем говоришь.
     * Меняем только сам вопрос, список категорий остаётся тем же.
     */
    private const val MENU_QUESTION = "О чём рассказать подробнее?"

    private fun menuTail(text: String, persona: Persona): String {
        if (!text.trimEnd().endsWith(MENU_QUESTION)) return text
        val tail = when (persona) {
            Persona.CARING -> "О чём рассказать подробнее? Расскажу спокойно и по порядку."
            Persona.BUSINESS -> "Назовите тему: «про деньги», «про поиск», «про маршруты»."
            Persona.PLAYFUL -> "О чём поболтаем? Выбирайте!"
        }
        return text.trimEnd().removeSuffix(MENU_QUESTION) + tail
    }

    // ---------------------------------------------------------------- заботливая

    /**
     * Заботливая: извиняется, когда не расслышала, и смягчает отказ — но не переписывает дело.
     * Её основная работа — тон, забота по данным дня и темп речи; лишние слова к каждому подтверждению
     * человек слышит как навязчивое «Хорошо, хорошо, хорошо».
     */
    private fun caring(text: String): String = listOf(
        "Не совсем поняла" to "Извините, не расслышала",
        "Не поняла" to "Извините, не расслышала",
        "Ничего не нашла" to "К сожалению, ничего не нашла",
        UNSUPPORTED to "Извините, $UNSUPPORTED_LOWER",
    ).fold(text) { acc, (from, to) -> acc.replaceFirst(from, to) }

    // ------------------------------------------------------------------- деловая

    /**
     * Деловая: только точки, никаких обращений и «пожалуйста», а подтверждение начинается с предмета:
     * «Записала расход: 500 ₽ — Продукты» → «Расход: 500 ₽ — Продукты».
     */
    private fun business(text: String): String {
        var t = text
            .replace("!", ".")
            // Примеры команд в подсказке заканчиваются многоточием — это не знак препинания, а пауза
            // в цитате: «добавь задачу…». Точкой её заменять нельзя, получится «добавь задачу.».
            .replace(Regex("\\.{2,}"), ".")
        BUSINESS_ERRORS.forEach { (from, to) -> t = t.replaceFirst(from, to) }
        t = t.replace(UNSUPPORTED, "Так не умею.")
        t = POLITE.replace(t, "")
        t = AFFECTION.replace(t, "")
        t = EMOJI_LEAD.replace(t, "")
        // Извинения — не деловое дело: «Извините, ничего не нашла» → «Ничего не нашла».
        t = SORRY_LEAD.replace(t, "")
        t = t.replaceFirst("К сожалению, ", "")
        BUSINESS_LEADS.forEach { (from, to) -> t = t.replaceFirst(from, to) }
        t = t.trimStart().replaceFirstChar { it.uppercase() }
        return tidy(t)
    }

    // ------------------------------------------------------------------ шутливая

    /** Шутливая: сначала обращение или реакция, а уж потом дело. Список и длинный текст не трогаем. */
    private fun playful(text: String, seed: Long, flags: Flags): String {
        var t = text
        PLAYFUL_ERRORS.forEach { (from, to) -> t = t.replaceFirst(from, to) }
        t = t.replace(UNSUPPORTED, "Ой, так я не умею.")
        val shortConfirmation = flags.changedData && !flags.waiting && '\n' !in t && t.length <= 160
        if (shortConfirmation) {
            val (address, mark) = ADDRESSES[((seed / 2) % ADDRESSES.size).toInt()]
            // После обращения с запятой первое слово — со строчной: «Золотце, добавила задачу…».
            t = if (mark == ", ") address + mark + lowercaseVerb(t) else address + mark + t
        }
        if (flags.changedData && !flags.waiting && seed % 4 == 0L) {
            // Приписка — отдельная фраза: «…— Продукты. Можно аплодировать», а не «…Продукты Можно…».
            val base = t.trimEnd().let { if (it.last() in ".!?…") it else "$it." }
            t = base + " " + FLOURISHES[((seed / 4) % FLOURISHES.size).toInt()]
        }
        return tidy(t)
    }

    // ------------------------------------------------------------------- словари

    /** Отказ устройства: заботливая извиняется, деловая сокращает, шутливая вздыхает. */
    private const val UNSUPPORTED = "На этом устройстве я так не умею."
    private const val UNSUPPORTED_LOWER = "на этом устройстве я так не умею."

    /** Вежливость, которую деловая не произносит: «Повторите, пожалуйста.» → «Повторите.» */
    private val POLITE = Regex("""(?iu)(?:,\s*)?(?<![а-яё])пожалуйста(?![а-яё])[,\s]*""")

    /** Ласковые обращения — только у шутливой. */
    private val AFFECTION = Regex(
        """(?iu)(?<![а-яё])(?:мой\s+хороший|моя\s+хорошая|золотце|солнце\s+моё|солнышко|дорогой|дорогая|родной|родная)(?![а-яё])[,\s!]*""",
    )

    /** Извинения в начале ответа — их деловая не произносит. */
    private val SORRY_LEAD = Regex("""^(?:Извините|Простите|Извини)[,.\s]+""")

    /** Эмоциональные вступления, которых у деловой нет. */
    private val EMOJI_LEAD = Regex("""^(?:Ой|Ох|Ура|Ого|Отлично|Замечательно|Конечно|Хорошо|Ага|Супер)[,.\s!]+""")

    /**
     * Деловая начинает с предмета. Правило срабатывает только на известных ведущих словах:
     * неизвестную фразу лучше оставить как есть, чем сломать смысл.
     */
    private val BUSINESS_LEADS = listOf(
        Regex("^(?:Создала|Создал|Записала|Записал) заметку ") to "Заметка ",
        Regex("^(?:Создала|Создал|Добавила|Добавил|Записала|Записал) идею ") to "Идея ",
        Regex("^(?:Добавила|Добавил|Записала|Записал|Создала|Создал) задачу ") to "Задача ",
        Regex("^(?:Поставила|Поставил|Создала|Создал) напоминание ") to "Напоминание ",
        Regex("^(?:Поставила|Поставил) будильник ") to "Будильник ",
        Regex("^Напомню ") to "Напоминание: ",
        // Только записи о деньгах: «Записала расход: 500 ₽» → «Расход: 500 ₽».
        // Глаголы вроде «Включила» не трогаем — «Включено: музыку» звучит хуже оригинала.
        Regex("^(?:Записала|Записал) (расход|доход|покупк\\p{L}*|трат\\p{L}*)") to "$1",
    )

    /** Деловая не смягчает: «не совсем» — лишнее слово. */
    private val BUSINESS_ERRORS = listOf(
        "Не совсем поняла" to "Не поняла",
    )

    private val PLAYFUL_ERRORS = listOf(
        "Не совсем поняла команду" to "Ой, не разобрала команду",
        "Не совсем поняла" to "Ой, не разобрала",
        "Не поняла" to "Ой, не разобрала",
    )

    /** Обращение (с запятой) или реакция (с восклицанием) — как это звучит в живой речи. */
    private val ADDRESSES = listOf(
        "Золотце" to ", ",
        "Солнце моё" to ", ",
        "Так-так" to "! ",
        "Оп-ля" to "! ",
        "Ага" to "! ",
    )

    /** Первое слово после обращения с запятой пишется со строчной — только для известных глаголов и предметов. */
    private val FIRST_WORD = Regex(
        "^(?:Добавила|Добавил|Записала|Записал|Запомнила|Запомнил|Создала|Создал|Поставила|Поставил|" +
            "Напомню|Включила|Включил|Открыла|Открыл|Нашла|Нашёл|Удалила|Удалил|Готово|Задача|Заметка|" +
            "Напоминание|Расход|Будильник)(?![а-яё])",
    )

    private fun lowercaseVerb(text: String): String =
        if (FIRST_WORD.containsMatchIn(text)) text.replaceFirstChar { it.lowercase() } else text

    /** Короткие приписки шутливой: без «вы/ты», чтобы обращение не спорило с ласковым «золотце». */
    private val FLOURISHES = listOf(
        "Готово в один миг!",
        "Я сегодня в ударе.",
        "Можно аплодировать.",
        "Сделано с огоньком!",
    )

    /** Двойные пробелы и оторванная от слова запятая — после выбрасывания слов. */
    private fun tidy(text: String): String = text
        .replace(Regex("""\s{2,}"""), " ")
        .replace(Regex("""\s+([,.;:])"""), "$1")
        .trim()
}
