package ai.nova.core.web

import ai.nova.core.nlp.AnswerShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ответ на конкретный вопрос — без энциклопедической статьи.
 *
 * Человек спросил версию или дату: он должен получить версию или дату. Разделы справки,
 * которые уместны в рассказе о предмете, здесь превращают ответ в статью «на тему».
 */
class AnswerShapeTest {

    private val source = WebSource(
        title = "Microsoft",
        site = "microsoft.com",
        url = "https://example.org/win",
        accessed = "2025-01-01",
        snippet = "Windows 11 вышла в октябре 2021 года.",
    )

    /** Ответ из трёх предложений: без намерения его разложили бы по разделам справки. */
    private val longAnswer =
        "Последняя версия Windows — Windows 11 24H2. Сборка 26100 вышла осенью 2024 года. " +
            "Обновиться можно через центр обновления."

    @Test
    fun конкретныйВопросНеПревращаетсяВСправку() {
        val plain = AnswerFormatter.display(longAnswer, emptyList(), EntityKind.SUBJECT)
        assertTrue(plain.contains("**"), "без намерения ответ раскладывается по разделам")

        val dated = AnswerFormatter.display(longAnswer, emptyList(), EntityKind.SUBJECT, AnswerShape.VALUE)
        assertFalse(dated.contains("**"), "ответ о версии остаётся коротким: $dated")
        assertTrue(dated.startsWith("Последняя версия"))
    }

    @Test
    fun рассказПроПредметСоХраняетРазделы() {
        val text = AnswerFormatter.display(longAnswer, emptyList(), EntityKind.SUBJECT, AnswerShape.DEFINITION)
        assertTrue(text.contains("**"))
    }

    @Test
    fun вступлениеВодуУбирается() {
        listOf("Конечно! Windows 11 вышла в октябре 2021 года.", "Давай разберёмся с этим. Дата — 2021 год.")
            .forEach { raw ->
                val clean = AnswerFormatter.tidy(raw)
                assertFalse(clean.startsWith("Конечно"), clean)
                assertFalse(clean.startsWith("Давай"), clean)
            }
    }

    /** Обращение и приветствие перед ответом — шум: человек спросил, а не поздоровался. */
    @Test
    fun обращениеИПриветствиеУбираются() {
        val clean = AnswerFormatter.tidy("Солнышко моё, привет! Windows 11 вышла в октябре 2021 года.")
        assertEquals("Windows 11 вышла в октябре 2021 года.", clean)
        val twice = AnswerFormatter.tidy("Золотце, здравствуй! Конечно! Дата — октябрь 2021 года.")
        assertEquals("Дата — октябрь 2021 года.", twice)
    }

    /** Приветствие вместо ответа и повтор списка — то, из-за чего ответ читается как сбой. */
    @Test
    fun приветствиеИПовторСпискаУбираются() {
        val listed = AnswerFormatter.tidy(
            "Солнышко моё, я тут, готова помогать.\n\nОсновные версии Windows:\n\n•  Windows 10\n•  Windows 11\n\n" +
                "Windows 10\nWindows 11",
        )
        assertEquals("Основные версии Windows:\n\n• Windows 10\n• Windows 11", listed)

        val stars = AnswerFormatter.tidy("Версии:\n\n* Windows 10\n* Windows 11\n\nWindows 10\nWindows 11")
        assertEquals("Версии:\n\n* Windows 10\n* Windows 11", stars)
    }

    /** Вступление о чувствах вместо ответа: «Как же я люблю рассказывать тебе правду!» — не ответ. */
    @Test
    fun признаниеВЛюбвиПередОтветомУбирается() {
        val clean = AnswerFormatter.tidy(
            "Золотце, солнышко моё, как же я люблю рассказывать тебе правду! Windows 11 вышла 5 октября 2021 года.",
        )
        assertEquals("Windows 11 вышла 5 октября 2021 года.", clean)
    }

    /** Служебная просьба о поиске — для программы: вслух человек слышал «поиск, рыбалка, щука». */
    @Test
    fun служебнаяСтрокаПоискаНеЧитается() {
        assertTrue(AnswerFormatter.isServiceLine("ПОИСК: рыбалка, щука, вода, приманка"))
        assertTrue(!AnswerFormatter.isServiceLine("Щуку ловят на блесну и воблер."))
        val said = AnswerFormatter.spoken("ПОИСК: рыбалка, щука, вода", emptyList())
        assertEquals("", said)
    }

    /** Пункты через пустую строку — один перечень: пустые строки между ними только растягивают ответ. */
    @Test
    fun пунктыПеречняИдутПлотно() {
        assertEquals(
            "• Спиннинг — способ ловли.\n• Донка — метод ловли.",
            AnswerFormatter.tidy("• Спиннинг — способ ловли.\n\n• Донка — метод ловли."),
        )
    }

    /** Один пункт из перечня — не список: маркер перед единственной фразой выглядит как сбой. */
    @Test
    fun одиночныйПунктБезМаркера() {
        assertEquals("Рыбалка — это хобби.", AnswerFormatter.tidy("•  Рыбалка — это хобби."))
        assertEquals(
            "Приманки:\n\n• Блесна\n• Воблер",
            AnswerFormatter.tidy("Приманки:\n\n• Блесна\n• Воблер"),
        )
    }

    @Test
    fun источникиОстаютсяПриЛюбомНамерении() {
        val text = AnswerFormatter.display(longAnswer, listOf(source), null, AnswerShape.DATE)
        assertTrue(text.contains("example.org"), text)
        assertTrue(text.startsWith("Последняя версия"), text)
        assertEquals(1, Regex("example\\.org").findAll(text).count())
    }
}
