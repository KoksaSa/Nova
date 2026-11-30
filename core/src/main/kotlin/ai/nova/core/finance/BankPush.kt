package ai.nova.core.finance

import ai.nova.core.nlp.ExpenseCategories

/**
 * Покупка, распознанная в уведомлении банковского приложения.
 *
 * Такие пуши приходят почти от всех банков: «Покупка 850 ₽ · ПЯТЁРОЧКА», «Оплата 1 250,00 RUB
 * в YANDEX GO». Нова разбирает их и записывает трату в расходы — без ручного ввода.
 */
data class BankPush(
    /** Сумма в копейках. */
    val amountMinor: Long,
    val currency: String,
    /** Доход это или трата: зачисления и возвраты в расходы не пишем. */
    val isIncome: Boolean,
    /** Магазин или получатель — то, что покажем в записи. */
    val merchant: String,
    /** Последние 4 цифры карты, если банк их прислал. */
    val card: String?,
    /** Банк, от которого пришло уведомление. */
    val bank: String,
    /** Исходный текст — для проверки пользователем. */
    val raw: String,
) {
    /**
     * Категория по названию магазина: «Пятёрочка» → «Продукты».
     * Магазина в уведомлении может не быть — тогда категорию подсказывает сам текст пуша
     * («Перевод», «Штраф», «Оплата связи»), а не глухое «Другое».
     */
    val category: String
        get() = if (isIncome) ExpenseCategories.INCOME
        else ExpenseCategories.categorize(merchant).takeIf { it != ExpenseCategories.OTHER }
            ?: ExpenseCategories.categorize(raw).takeIf { it != ExpenseCategories.OTHER }
            ?: ExpenseCategories.OTHER

    /** Что это была за операция, если банк не назвал магазин: «Покупка», «Списание», «Перевод». */
    val operation: String
        get() = when {
            Regex("""(?iu)(?<![а-яёa-z])покупк""").containsMatchIn(raw) -> "Покупка"
            Regex("""(?iu)(?<![а-яёa-z])оплат""").containsMatchIn(raw) -> "Оплата"
            Regex("""(?iu)(?<![а-яёa-z])снят""").containsMatchIn(raw) -> "Снятие наличных"
            Regex("""(?iu)(?<![а-яёa-z])перевод""").containsMatchIn(raw) -> "Перевод"
            else -> "Списание"
        }

    /**
     * Описание записи: где потрачено, а если банк магазин не прислал — что за операция.
     * Название банка сюда не попадает: «Сбер · карта 8123» ничего не говорило о трате.
     */
    val description: String
        get() = buildString {
            append(merchant.ifBlank { operation })
            card?.let { append(" · карта ").append(it) }
        }

    /**
     * Один и тот же пуш банки часто присылают дважды (приложение и виджет).
     * Ключ без времени: одинаковые сумма и магазин в пределах нескольких минут — дубль.
     */
    val dedupKey: String get() = "$amountMinor|${merchant.lowercase().trim()}|$isIncome"
}

/**
 * Разбор банковских пушей. Только чистая логика: пакеты, тексты и суммы.
 * Всё, что связано с уведомлениями Android, остаётся в приложении.
 */
object BankPushParser {
    /** Банковские приложения, чьи пуши разбираем. Ключ — пакет, значение — название банка. */
    private val BANKS: Map<String, String> = mapOf(
        "ru.sberbankmobile" to "Сбер",
        "ru.sberbank.online" to "Сбер",
        "com.idamob.tinkoff.android" to "Т-Банк",
        "ru.tinkoff.mb" to "Т-Банк",
        "com.tinkoff.tinkoff" to "Т-Банк",
        "ru.tinkoff.investing" to "Т-Банк",
        "ru.alfabank.mobile.android" to "Альфа-Банк",
        "ru.alfabank.oavdo.amobile" to "Альфа-Банк",
        "ru.vtb24.mobilebanking.android" to "ВТБ",
        "ru.raiffeisen.mobile" to "Райффайзен",
        "ru.gazprombank.android.mobilebank" to "Газпромбанк",
        "ru.rosbank.android" to "Росбанк",
        "ru.sovcombank.halva" to "Совкомбанк",
        "ru.sovcombank.mobile" to "Совкомбанк",
        "ru.openbank.mobile" to "Открытие",
        "ru.ozon.ozonbank" to "Озон Банк",
        "ru.ozon.finance" to "Озон Банк",
        "com.yandex.bank" to "Яндекс Банк",
        "ru.yandex.mobilebank" to "Яндекс Банк",
        "ru.psbank.mobile" to "ПСБ",
        "ru.promsvyazbank.mobilebank" to "ПСБ",
        "ru.mts.bank" to "МТС Банк",
        "ru.mts.mtbank" to "МТС Банк",
        "ru.pochtabank.mobile" to "Почта Банк",
        "ru.homecredit.mobile" to "Хоум Банк",
        "ru.uralsib.mobile" to "Уралсиб",
        "ru.akbars.mobile" to "Ак Барс",
        "ru.rncb.mobile" to "РНКБ",
        "ru.bspb.mobile" to "БСПБ",
    )

    /** Название банка по пакету или null, если это не банк. */
    fun bank(pkg: String): String? = BANKS[pkg]

    /** Какие банки уже поддерживаются — показываем в настройках. */
    val supportedBanks: List<String> get() = BANKS.values.distinct().sorted()

    // «850 ₽», «1 234,50 руб», «1250.00 RUB», «1 234 рубля». Флаг u обязателен: без него
    // Java не складывает регистр кириллицы и «Баланс» не совпадёт с «баланс».
    private val AMOUNT = Regex(
        """(\d{1,3}(?:[\s\u00A0\u202F]\d{3})+(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)\s*(₽|руб(?:\.|лей|ля|ль)?|р\.|rub)""",
        setOf(RegexOption.IGNORE_CASE),
    )

    /**
     * Поступление. Слова, которые банк пишет только про деньги «на счёт»: раньше «Перевод 23 000 ₽»
     * без получателя уходил в расходы, и зарплата портила статистику.
     */
    private val INCOME_WORDS = Regex(
        """(?iu)(?<![а-яёa-z])(зачислен|пополнен|поступлен|поступил|пришл|возврат|вернул|перевод от|отправител|""" +
            """получен|начислен|доход|зарплат|аванс|кэшбэк|кешбэк)""",
    )
    /** Явная трата: если банк пишет так, это расход даже без названия магазина. */
    private val EXPENSE_WORDS = Regex(
        """(?iu)(?<![а-яёa-z])(покупка|покупку|оплата|оплачен|списание|списано|снятие|снято|платёж|платеж|""" +
            """комисси|штраф|подписк|отправлен|расход)""",
    )
    /** Перевод: трата, только если назван получатель. Иначе это поступление (в том числе между своими). */
    private val TRANSFER = Regex("""(?iu)(?<![а-яёa-z])(перевод|перевели|перевел|перевёл|сбп)""")
    private val RECIPIENT = Regex("""(?iu)(получател|кому|на счёт получател|на счет получател)""")

    /**
     * Одноразовые коды, пароли и подтверждения входа. Такие уведомления не должны даже попадать в разбор:
     * слушатель отбрасывает их до любой обработки ([isSecret]), а не полагается только на фильтр ниже.
     */
    private val SECRET = Regex(
        """(?iu)(код[\s:-]|код подтвержд|одноразов|пароль|password|passcode|otp\b|verification code|security code|\bpin\b|пин-код|никому не сообщайте|не сообщайте|подтвердите вход|вход в|авторизац|2fa|двухфактор)""",
    )

    /** Похоже на одноразовый код или пароль: это не трата, и хранить такой текст нельзя. */
    fun isSecret(title: String, text: String): Boolean = SECRET.containsMatchIn("$title · $text")

    // Служебные пуши: сумма есть, но траты нет. Никогда не пишем.
    private val HARD_SKIP = Regex(
        """(?iu)(код подтвержд|пароль|выписк|кэшбэк|кешбэк|бонус|акци|предложен|тариф|лимит|доступн|рейтинг|страховк|инвест|ставк|одобрен|заявк|подписк|напомин|между своими|между счетами|между вашими|внутрибанковск)""",
    )

    // «Баланс 12 340 ₽» — служебное, но в настоящей покупке банк пишет его рядом: гасим только без признаков операции.
    private val SOFT_SKIP = Regex("""(?iu)(баланс|остаток)""")

    private val CARD = Regex("""[*•·]{1,}\s?(\d{4})""")

    /** Слова, которые не могут быть названием магазина. */
    private val NOT_MERCHANT = setOf(
        "покупка", "покупку", "оплата", "оплачено", "списание", "перевод", "платёж", "платеж", "карта", "картой",
        "счет", "счёт", "успешно", "банк", "операция", "операции", "средства", "sms", "смс", "сообщение",
    )

    /**
     * Разбор уведомления. [knownBank] — название банка, если пакет известен; иначе null,
     * и тогда разбор идёт строже: такое уведомление никогда не пишется без подтверждения.
     */
    fun parse(title: String, text: String, knownBank: String?): BankPush? {
        val raw = listOf(title, text).filter { it.isNotBlank() }.joinToString(" · ").trim()
        if (raw.isBlank()) return null
        if (isSecret(title, text) || HARD_SKIP.containsMatchIn(raw)) return null
        val saysIncome = INCOME_WORDS.containsMatchIn(raw)
        val saysExpense = EXPENSE_WORDS.containsMatchIn(raw)
        val amount = AMOUNT.find(raw) ?: return null
        // Знак перед суммой: «+5000 ₽» — поступление, «−500 ₽» — списание. Банки пишут так почти всегда.
        val sign = signOf(raw, amount.range.first)
        if (SOFT_SKIP.containsMatchIn(raw) && !saysIncome && !saysExpense && sign == 0) return null
        // У незнакомого пакета без явного «покупка/оплата/списание» или знака не рискуем.
        if (knownBank == null && !saysIncome && !saysExpense && sign == 0) return null
        val amountMinor = toMinor(amount.groupValues[1]) ?: return null
        if (amountMinor <= 0) return null
        val merchant = merchant(text.ifBlank { raw }, amount.value).orEmpty()
        if (knownBank == null && merchant.isBlank()) return null
        // «Перевод 23 000 ₽» без получателя — это поступление или перевод между своими счетами,
        // а не трата. Раньше такие пуши попадали в расходы и портили статистику.
        val transferWithoutRecipient = TRANSFER.containsMatchIn(raw) && !RECIPIENT.containsMatchIn(raw) && !saysExpense
        return BankPush(
            amountMinor = amountMinor,
            currency = "RUB",
            // «Перевод от Ивана +5000 ₽» — это доход, хотя слово «перевод» есть и в тратах:
            // решает знак суммы, а без него — слово «зачисление/поступление/возврат».
            isIncome = when {
                sign > 0 -> true
                sign < 0 -> false
                saysIncome -> true
                transferWithoutRecipient -> true
                else -> false
            },
            merchant = merchant,
            card = CARD.find(raw)?.groupValues?.get(1),
            bank = knownBank ?: "Банк",
            raw = raw,
        )
    }

    /** 1 — перед суммой «+», −1 — «−»/«-», 0 — знака нет. */
    private fun signOf(raw: String, amountStart: Int): Int {
        val before = raw.substring(maxOf(0, amountStart - 5), amountStart)
        val plus = before.contains('+')
        val minus = before.any { it == '-' || it == '−' || it == '–' }
        return when {
            plus && !minus -> 1
            minus && !plus -> -1
            else -> 0
        }
    }

    /** «1 234,50» → 123450 копеек. */
    fun toMinor(value: String): Long? {
        val cleaned = value.replace(Regex("""[\s\u00A0\u202F]"""), "").replace(',', '.')
        val parts = cleaned.split('.')
        val rub = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val kop = parts.getOrNull(1)?.let { (it + "00").take(2).toLongOrNull() } ?: 0L
        return rub * 100 + kop
    }

    /**
     * Магазин из текста. Банки пишут по-разному:
     * «Покупка 850 ₽ · ПЯТЁРОЧКА», «Оплата 1 250 ₽ в YANDEX GO», «Покупка в магазине МАГНИТ: 500 ₽».
     */
    private fun merchant(text: String, amountText: String): String? {
        val segments = text.split('·', '•', '|', '\n', ';', '.')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        // «Сбер · карта 8123» — это банк и карта, а не магазин: такие строки пропускаем целиком.
        val usable = segments.filter { !bankOnlySegment(it) }
        // Сумма и магазин в одном куске: «Оплата 1 250 ₽ в YANDEX GO прошла успешно».
        for (segment in usable) {
            if (!segment.contains(amountText)) continue
            Regex("""(?iu)(?<![а-яёa-z])в\s+(\S.*)$""").find(segment)?.let { match ->
                cleanMerchant(match.groupValues[1])?.let { return it }
            }
        }
        // Магазин отдельным куском: «ПЯТЁРОЧКА», «MAGNUM CASH&CARRY», «ПЯТЁРОЧКА 1234».
        for (segment in usable) {
            if (segment.contains(amountText)) continue
            if (HARD_SKIP.containsMatchIn(segment) || SOFT_SKIP.containsMatchIn(segment)) continue
            // Цифра в куске — ещё не повод выбрасывать его: у магазина часто есть номер точки.
            // Выбрасываем только строки без названия — дату, время, маску карты, остаток.
            if (Regex("""\d""").containsMatchIn(segment) && !storeWithNumber(segment)) continue
            cleanMerchant(segment)?.let { return it }
        }
        return null
    }

    /** Служебное начало строки: «Баланс 100 ₽», «Карта *8123», «Операция 08:45». */
    private val SERVICE_START = Regex(
        """(?iu)^(?:баланс|остаток|доступно|карта|картой|счет|счёт|код|дата|время|операция|сумма|комисси|лимит|платеж|платёж|перевод|списание|покупка|оплата)\b""",
    )

    /** Имя банка с номером карты: «Sber 8013», «Тинькофф ••8123» — это не магазин. */
    private val BANK_LABEL = Regex(
        """(?iu)^(?:сбер\w*|sber\w*|тинькофф\w*|tinkoff\w*|т-?банк\w*|альфа\w*|alfa\w*|втб\w*|vtb\w*|""" +
            """райф\w*|газпромбанк\w*|росбанк\w*|совкомбанк\w*|открытие|озон|яндекс|псб|мтс|почта|хоум|уралсиб\w*|ак\s*барс|рнкб|бспб)\b""",
    )

    /** «ПЯТЁРОЧКА 1234», «АЗС 42» — название точки с номером, а не служебная строка с цифрами. */
    private fun storeWithNumber(segment: String): Boolean {
        val v = segment.trim()
        if (SERVICE_START.containsMatchIn(v) || BANK_LABEL.containsMatchIn(v)) return false
        val m = Regex("""^(.+?)\s+\d{1,6}$""").find(v) ?: return false
        return m.groupValues[1].count { it.isLetter() } >= 3
    }

    /**
     * Строка целиком про банк и карту: «Сбер», «Sber 8013», «Карта *8123», «Сбербанк · карта 8123».
     * Такие строки в поиске магазина пропускаем: иначе названием траты становился банк.
     * «Яндекс Go» или «МТС Деньги» магазином остаются — там есть второе слово.
     */
    private fun bankOnlySegment(segment: String): Boolean {
        val v = segment.trim().trim('·', '•', '*', ' ')
        if (v.isEmpty()) return false
        if (!BANK_LABEL.containsMatchIn(v)) return false
        val words = v.split(Regex("""[\s·•*&/,.]+""")).filter { it.isNotBlank() }
        // Остались только банк, карта, цифры и служебные слова — это не магазин.
        val rest = words.filterNot { w ->
            w.any { it.isDigit() } || Regex("""(?iu)^(?:карта|картой|карту|счет|счёт|счету|баланс|остаток|операция|сбер\w*|sber\w*|тинькофф\w*|tinkoff\w*|т-?банк\w*|альфа\w*|альфабанк|alfa\w*|втб\w*|vtb\w*|райф\w*|газпромбанк\w*|росбанк\w*|совкомбанк\w*|открытие|озон|яндекс|псб|мтс|почта|хоум|уралсиб\w*|ак|барс|рнкб|бспб|банк)$""").matches(w)
        }
        return rest.isEmpty()
    }

    /** Магазин не может быть названием банка: «Сбер», «Тинькофф», «Альфа-Банк». */
    private fun bankNameOnly(v: String): Boolean = bankOnlySegment(v)

    private fun cleanMerchant(raw: String): String? {
        var v = raw.trim().trim('"', '«', '»', '\'', ':', ',', '—', '-', '.')
        v = Regex("""(?iu)\s+(?:прошл\w*|успешн\w*|выполнен\w*|одобрен\w*|подтвержден\w*|зачислен\w*)(?:\s.*)?$""").replace(v, "")
        v = Regex("""(?iu)^(?:в\s+)?(магазине|магазин|аптеке|аптека|кафе|ресторане|сервисе|сайте)\s+""").replace(v, "")
        v = Regex("""(?iu)\s+(?:по карте|картой|карта)\b.*$""").replace(v, "")
        v = Regex("""\s*[*•·]{1,}\s?\d{4}\s*$""").replace(v, "")
        v = Regex("""\s{2,}""").replace(v.trim(), " ")
        if (v.length < 3) return null
        if (v.lowercase() in NOT_MERCHANT) return null
        // «Сбер», «Sber 8013», «Карта *8123» — не магазин.
        if (bankNameOnly(v)) return null
        // Банки пишут магазины капсом: «ПЯТЁРОЧКА» → «Пятёрочка». Латиницу не трогаем: «MAGNUM CASH&CARRY».
        if (v.length > 4 && v.none { it in 'a'..'z' || it in 'A'..'Z' } && v == v.uppercase()) {
            v = v.lowercase().replaceFirstChar { it.titlecase() }
        }
        return v.take(60)
    }
}
