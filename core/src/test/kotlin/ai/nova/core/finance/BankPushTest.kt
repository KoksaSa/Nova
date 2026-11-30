package ai.nova.core.finance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Разбор банковских пушей: тексты взяты из настоящих уведомлений банков. */
class BankPushTest {
    private fun parse(title: String, text: String, bank: String? = "Сбер") = BankPushParser.parse(title, text, bank)

    @Test fun sberPurchase() {
        val push = parse("СберБанк", "Покупка 850 ₽\nПЯТЁРОЧКА. Баланс 12 340 ₽") ?: error("не разобрано")
        assertEquals(85_000, push.amountMinor)
        assertFalse(push.isIncome)
        assertEquals("Пятёрочка", push.merchant)
        assertEquals("Продукты", push.category)
    }

    @Test fun tbankPurchaseWithCard() {
        val push = parse("Т-Банк", "Покупка 1 250,50 ₽\nMAGNUM CASH&CARRY\nКарта *5678") ?: error("не разобрано")
        assertEquals(125_050, push.amountMinor)
        assertEquals("5678", push.card)
        assertTrue(push.description.contains("карта 5678"))
    }

    @Test fun alfaPaymentInShop() {
        val push = parse("Альфа-Банк", "Оплата 1 250,00 RUB в YANDEX GO прошла успешно") ?: error("не разобрано")
        assertEquals(125_000, push.amountMinor)
        assertTrue(push.merchant.contains("YANDEX GO", ignoreCase = true))
        assertEquals("Транспорт", push.category)
    }

    @Test fun incomeIsIncome() {
        val push = parse("СберБанк", "Зачисление 50 000 ₽\nЗарплата") ?: error("не разобрано")
        assertTrue(push.isIncome)
        assertEquals("Доходы", push.category)
    }

    @Test fun incomingTransferWithPlusIsIncome() {
        // Раньше «перевод» в тексте делал такое поступление расходом.
        val push = parse("Т-Банк", "Перевод от ИВАН И. +5 000 ₽\nКарта *5678") ?: error("не разобрано")
        assertTrue(push.isIncome)
        assertEquals(500_000, push.amountMinor)
        assertEquals("Доходы", push.category)
    }

    @Test fun plusSignAloneIsIncome() {
        val push = parse("СберБанк", "Поступление на карту +5000 ₽") ?: error("не разобрано")
        assertTrue(push.isIncome)
        assertEquals(500_000, push.amountMinor)
    }

    @Test fun minusSignIsExpense() {
        val push = parse("СберБанк", "Списание −500 ₽ · ПЯТЁРОЧКА") ?: error("не разобрано")
        assertFalse(push.isIncome)
        assertEquals(50_000, push.amountMinor)
        assertEquals("Продукты", push.category)
    }

    @Test fun plusSignIsIncomeForUnknownApp() {
        val push = BankPushParser.parse("Банк", "Зачисление +5000 ₽ · ИВАН И.", null) ?: error("не разобрано")
        assertTrue(push.isIncome)
        assertEquals("Доходы", push.category)
    }

    @Test fun skipsBalanceAndCodes() {
        assertNull(parse("СберБанк", "Код подтверждения 1234. Никому не сообщайте"))
        assertNull(parse("СберБанк", "Баланс 12 340 ₽"))
        assertNull(parse("СберБанк", "Кэшбэк за март: 320 ₽"))
        assertNull(parse("Т-Банк", "Перевод между своими счетами 10 000 ₽"))
    }

    @Test fun secretCodesAreDetectedBeforeParsing() {
        assertTrue(BankPushParser.isSecret("СберБанк", "Код: 4821. Никому не сообщайте"))
        assertTrue(BankPushParser.isSecret("Т-Банк", "Одноразовый пароль 123456 для входа"))
        assertTrue(BankPushParser.isSecret("Google", "Your verification code is 998877"))
        assertTrue(BankPushParser.isSecret("Банк", "Подтвердите вход: 5566. Списание 1 ₽"))
        assertNull(parse("Банк", "Подтвердите вход: 5566. Списание 1 ₽"))
        assertFalse(BankPushParser.isSecret("СберБанк", "Покупка 850 ₽ · ПЯТЁРОЧКА"))
    }

    @Test fun skipsNotificationsWithoutAmount() {
        assertNull(parse("СберБанк", "Успейте оформить карту с кэшбэком 5%"))
    }

    @Test fun unknownPackageNeedsExplicitWord() {
        // Незнакомый пакет: без «покупка/оплата/списание» не пишем ничего.
        assertNull(BankPushParser.parse("Доставка", "Ваш заказ 850 ₽ в пути", null))
        // С явным словом — разбираем, но приложение спросит подтверждение.
        val push = BankPushParser.parse("Магазин", "Списание 850 ₽ · ПЕРВЫЙ МЕБЕЛЬНЫЙ", null) ?: error("не разобрано")
        assertEquals("Первый мебельный", push.merchant)
        assertEquals("Банк", push.bank)
    }

    @Test fun thousandsAreParsed() {
        assertEquals(123_450, BankPushParser.toMinor("1 234,50"))
        assertEquals(1_234_500, BankPushParser.toMinor("12 345"))
        assertEquals(99_900, BankPushParser.toMinor("999"))
        assertEquals(85_000, BankPushParser.toMinor("850,00"))
        assertNull(BankPushParser.toMinor("abc"))
    }

    @Test fun sameKeyForRepeatedPush() {
        val a = parse("СберБанк", "Покупка 850 ₽ · ПЯТЁРОЧКА") ?: error("не разобрано")
        val b = parse("СберБанк", "Покупка 850 ₽ · Пятёрочка. Баланс 100 ₽") ?: error("не разобрано")
        assertEquals(a.dedupKey, b.dedupKey)
    }

    /**
     * Номер точки в названии магазина — не повод выбросить магазин: раньше такой пуш оставался
     * без названия, и трата уходила в «Другое».
     */
    @Test fun storeWithNumberIsStillAMerchant() {
        val push = parse("СберБанк", "Покупка 850 ₽\nПЯТЁРОЧКА 1234") ?: error("не разобрано")
        assertTrue(push.merchant.startsWith("Пятёрочка"), push.merchant)
        assertEquals("Продукты", push.category)
        // А служебные строки с цифрами магазином не становятся.
        assertNull(parse("СберБанк", "Покупка 500 ₽ · Баланс 1 000 ₽")?.merchant?.takeIf { it.isNotBlank() })
    }

    /**
     * «Sber 8013» — это карта, а не магазин: имя банка и карты не должно становиться описанием траты.
     * Раньше источник выглядел как «Сбер · карта 8123» — непонятно, где потрачено.
     */
    @Test fun cardLabelIsNotAMerchant() {
        val push = parse("СберБанк", "Списание 300 ₽\nSber *8013") ?: error("не разобрано")
        assertEquals("", push.merchant)
        assertEquals("Списание · карта 8013", push.description)
        assertEquals(0, push.category.count { it.isDigit() })
    }

    /** Заголовок уведомления — название банка: он не должен подменять магазин. */
    @Test fun bankTitleIsNotTheMerchant() {
        val push = parse("Сбер", "Покупка 1 162,00 ₽\nПЯТЁРОЧКА\nКарта *8123. Баланс 78 208,66 ₽") ?: error("не разобрано")
        assertEquals("Пятёрочка", push.merchant)
        assertEquals("Продукты", push.category)
        assertTrue(push.description.startsWith("Пятёрочка"), push.description)
        assertTrue(!push.description.contains("Сбер"), push.description)
    }

    /** Банк не прислал магазин — в описании операция, а не банк с картой. */
    @Test fun descriptionWithoutMerchantNamesTheOperation() {
        val push = parse("Сбер", "Покупка 533,01 ₽. Карта *8123. Баланс 78 208,66 ₽") ?: error("не разобрано")
        assertEquals("", push.merchant)
        assertEquals("Покупка · карта 8123", push.description)
        assertFalse(push.description.contains("Сбер"))
    }

    /** Поступление на карту — не расход, даже если банк не написал слово «зачисление». */
    @Test fun incomingTransferWithoutRecipientIsNotAnExpense() {
        val push = parse("Сбер", "Перевод 23 000 ₽. Карта *8123") ?: error("не разобрано")
        assertTrue(push.isIncome)
        assertEquals("Доходы", push.category)
        assertEquals(2_300_000, push.amountMinor)
    }

    /** А перевод с названным получателем — настоящая трата. */
    @Test fun outgoingTransferWithRecipientIsExpense() {
        val push = parse("Сбер", "Перевод 5 000 ₽. Получатель ИВАН И. Карта *8123") ?: error("не разобрано")
        assertFalse(push.isIncome)
    }

    @Test fun salaryAndRefillAreIncome() {
        assertTrue(parse("Сбер", "Зарплата 55 172,66 ₽. Карта *8123")?.isIncome == true)
        assertTrue(parse("Сбер", "Пополнение 10 000 ₽. Карта *8123")?.isIncome == true)
        assertTrue(parse("Сбер", "Поступление 1 000 ₽ от АННЫ. Карта *8123")?.isIncome == true)
    }

    /** Категорию подсказывает текст пуша, когда магазина в уведомлении нет. */
    @Test fun categoryComesFromPushText() {
        assertEquals("Переводы", parse("СберБанк", "Списание 500 ₽\nПеревод на карту")?.category)
        assertEquals("Транспорт", parse("СберБанк", "Списание 400 ₽\nОплата такси")?.category)
    }

    @Test fun knownBanksAreMapped() {
        assertEquals("Сбер", BankPushParser.bank("ru.sberbankmobile"))
        assertEquals("Т-Банк", BankPushParser.bank("com.idamob.tinkoff.android"))
        assertNull(BankPushParser.bank("org.telegram.messenger"))
        assertTrue(BankPushParser.supportedBanks.size >= 10)
    }
}
