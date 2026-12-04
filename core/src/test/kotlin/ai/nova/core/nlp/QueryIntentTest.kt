package ai.nova.core.nlp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Одна тема — разные намерения.
 *
 * Все вопросы ниже про Windows, но ответы на них должны быть разными: определением, версией,
 * датой, списком. Если классификатор возвращает одно и то же, помощник снова выдаст справку.
 */
class QueryIntentTest {
    private fun shape(question: String) = IntentResolver.of(question).shape

    @Test
    fun десятьВопросовПроОднуТемуДаютРазныеНамерения() {
        val expected = mapOf(
            "Что такое Windows?" to AnswerShape.DEFINITION,
            "Какая последняя версия Windows?" to AnswerShape.VALUE,
            "Когда вышла Windows 11?" to AnswerShape.DATE,
            "Кто создал Windows?" to AnswerShape.PERSON,
            "Почему появилась Windows 11?" to AnswerShape.CAUSE,
            "Сколько стоит лицензия Windows?" to AnswerShape.AMOUNT,
            "Как установить Windows?" to AnswerShape.METHOD,
            "Чем Windows 10 отличается от Windows 11?" to AnswerShape.COMPARISON,
            "Перечисли основные версии Windows." to AnswerShape.LIST,
            "Windows 11 поддерживает Android-приложения?" to AnswerShape.CONFIRM,
        )
        expected.forEach { (question, shape) ->
            assertEquals(shape, shape(question), question)
        }
        // Разные намерения — значит и ответы будут устроены по-разному.
        assertTrue(expected.values.toSet().size >= 10)
    }

    /** Один и тот же вопрос можно задать как угодно: падежи, порядок слов, разговорные обороты. */
    @Test
    fun разговорныеФормулировкиОдногоНамерения() {
        val same = listOf(
            "Какая последняя версия Windows?",
            "Какую версию Windows сейчас лучше установить?",
            "На какой версии Windows остановились?",
            "Последняя версия Windows — какая?",
            "Что сейчас самое новое из Windows?",
            "Как называется самая новая версия Windows?",
        )
        same.forEach { assertEquals(AnswerShape.VALUE, shape(it), it) }
    }

    /** Опечатки и ошибки распознавания не должны менять намерение. */
    @Test
    fun опечаткиИОшибкиРаспознавания() {
        assertEquals(AnswerShape.DATE, shape("кагда вышла windows 11"), "кагда → когда")
        assertEquals(AnswerShape.AMOUNT, shape("сколко стоит лицензия windows"), "сколко → сколько")
        assertEquals(AnswerShape.VALUE, shape("какая последня версия виндовс"), "последня → последняя")
    }

    /** «Сейчас», «последняя», «актуальная» — это требование свежих данных, а не обычный вопрос. */
    @Test
    fun свежиеДанныеОтмечаютсяОтдельно() {
        assertTrue(IntentResolver.of("Какая последняя версия Windows?").fresh)
        assertTrue(IntentResolver.of("Какая сейчас актуальная версия Android?").fresh)
        assertTrue(!IntentResolver.of("Когда вышла Windows 11?").fresh)
    }

    /** «А какая у неё последняя версия» — предмет и намерение берутся из контекста, а не из местоимения. */
    @Test
    fun продолжениеРазговораДержитТему() {
        val version = IntentResolver.of("А какая у неё последняя версия?", previousName = "windows 11")
        assertEquals(AnswerShape.VALUE, version.shape)
        assertTrue(version.fromContext)
        assertTrue(version.fresh)

        val betrayal = IntentResolver.of("А почему он предал Императора?", previousName = "хорус")
        assertEquals(AnswerShape.CAUSE, betrayal.shape)
        assertTrue(betrayal.fromContext)

        // Новый вопрос без отсылки к прошлому тем же не считается.
        assertTrue(!IntentResolver.of("Почему небо голубое?", previousName = "windows 11").fromContext)
    }

    @Test
    fun перечислениеИСравнение() {
        assertEquals(AnswerShape.LIST, shape("Какие легионы остались верны Императору?"))
        assertEquals(AnswerShape.LIST, shape("Назови все легионы Хаоса"))
        assertEquals(AnswerShape.LIST, shape("Какие существуют модели Qwen?"))
        assertEquals(AnswerShape.COMPARISON, shape("В чём разница между Space Marines и Custodes?"))
        assertEquals(AnswerShape.COMPARISON, shape("Что лучше, Windows 10 или Windows 11?"))
        // Один объект и вопрос «что посоветуешь» — это не сравнение, а конкретная рекомендация.
        assertEquals(AnswerShape.VALUE, shape("Какая видеокарта лучше?"))
    }

    @Test
    fun рассказПроПредметОстаётсяРассказом() {
        assertEquals(AnswerShape.OVERVIEW, shape("Расскажи подробнее о Windows 11"))
        assertEquals(AnswerShape.OVERVIEW, shape("Расскажи о зимородке"))
        assertEquals(AnswerShape.METHOD, shape("Как работает процессор"))
        assertEquals(AnswerShape.DEFINITION, shape("Что означает слово процессор?"))
    }

    /** Подсказка модели меняется вместе с намерением: дата — не рассказ, подтверждение — не справка. */
    /**
     * Промпт: справку просим только у рассказа о предмете. Иначе «начни так: **Термин** — что это»
     * перебивает намерение, и на вопрос о версии приходит определение предмета.
     */
    @Test
    fun справкаПроПредметНеПеребиваетКонкретныйВопрос() {
        val date = ai.nova.core.ai.LocalChat.systemPrompt("Нова", "Алексей", "", QueryIntent(AnswerShape.DATE))
        assertTrue(!date.contains("**Термин**"), "на вопрос о дате модель снова просят писать справку")
        assertTrue(date.contains("Ответь датой"), "подсказка о дате не дошла до модели: $date")

        val overview = ai.nova.core.ai.LocalChat.systemPrompt("Нова", "Алексей", "", QueryIntent(AnswerShape.OVERVIEW))
        assertTrue(overview.contains("**Термин**"), "рассказ о предмете остался без плана")
    }

    /** Просьбы посоветовать и «на что ловить» — это перечень, а не рассказ о предмете. */
    @Test
    fun советИВыборДаютПеречень() {
        assertEquals(AnswerShape.LIST, shape("Посоветуй почитать книгу про космос"))
        assertEquals(AnswerShape.LIST, shape("На что лучше ловить щуку?"))
        assertEquals(AnswerShape.LIST, shape("Расскажи, какие легионы лояльны императору"))
    }

    @Test
    fun подсказкаМоделиЗависитОтНамерения() {
        val hints = AnswerShape.entries.map { QueryIntent(it).instruction }
        assertEquals(hints.size, hints.toSet().size, "у каждого намерения своя подсказка")
        assertTrue(QueryIntent(AnswerShape.DATE).instruction.startsWith("Ответь датой"))
        assertTrue(QueryIntent(AnswerShape.CONFIRM).instruction.contains("«Да»"))
        // Разделы уместны только в рассказе о предмете.
        assertTrue(QueryIntent(AnswerShape.OVERVIEW).wantsSections)
        assertTrue(!QueryIntent(AnswerShape.VALUE).wantsSections)
        assertTrue(!QueryIntent(AnswerShape.DATE).wantsSections)
    }
}
