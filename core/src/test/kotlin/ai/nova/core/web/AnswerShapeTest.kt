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

    @Test
    fun источникиОстаютсяПриЛюбомНамерении() {
        val text = AnswerFormatter.display(longAnswer, listOf(source), null, AnswerShape.DATE)
        assertTrue(text.contains("example.org"), text)
        assertTrue(text.startsWith("Последняя версия"), text)
        assertEquals(1, Regex("example\\.org").findAll(text).count())
    }
}
