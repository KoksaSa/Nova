package ai.nova.app

import ai.nova.app.voice.StopWords
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StopWordsTest {
    @Test fun wholePhraseIsStop() {
        assertTrue(StopWords.isStop("стоп"))
        assertTrue(StopWords.isStop("Нова, хватит"))
        assertTrue(StopWords.isStop("замолчи пожалуйста"))
        assertFalse(StopWords.isStop("стоп-сигнал на машине"))
        assertFalse(StopWords.isStop("сегодня у вас стоп"))
    }

    /** Фоновый микрофон слышит ответ Новы: «стоп» в конце накопленной фразы — тоже команда. */
    @Test fun tailOfStreamIsStop() {
        assertTrue(StopWords.endsWithStop("сегодня у вас три задачи стоп"))
        assertTrue(StopWords.endsWithStop("погода в москве хватит говорить"))
        assertTrue(StopWords.endsWithStop("нова стоп"))
        assertFalse(StopWords.endsWithStop("сегодня у вас три задачи"))
        assertFalse(StopWords.endsWithStop(""))
    }

    /** Пока Нова читает длинный текст, перебить её можно и просто позвав по имени — оно должно быть в словаре. */
    @Test fun nameAloneInterrupts() {
        assertTrue(StopWords.isName("нова"))
        assertTrue(StopWords.isName("Нова, послушай"))
        assertTrue(StopWords.isName("нова выключи музыку"))
        assertTrue(StopWords.isName("слушай нова"))
        assertFalse(StopWords.isName("новая погода на завтра"))
        assertFalse(StopWords.isName("я нова и готова помочь"))
        assertFalse(StopWords.isName("сегодня в москве тепло"))
        assertFalse(StopWords.isName(""))
    }

    /**
     * Имя в конце накопленной фразы — тоже обращение: пока Нова читает сказку, в распознаватель
     * приходит «[unk] нова», и прежняя проверка «вся фраза — это имя» его отбрасывала.
     */
    @Test fun nameAtTheTailInterrupts() {
        assertTrue(StopWords.endsWithName("нова"))
        assertTrue(StopWords.endsWithName("[unk] нова"))
        assertTrue(StopWords.endsWithName("и жили они долго нова"))
        assertTrue(StopWords.endsWithName("Нова, стоп"))
        assertFalse(StopWords.endsWithName("новая погода на завтра"))
        assertFalse(StopWords.endsWithName("новая книга в магазине"))
        assertFalse(StopWords.endsWithName(""))
    }

    /** Распознаватель не услышит имя, которого нет в его словаре. */
    @Test fun grammarKnowsStopWordsAndName() {
        val g = StopWords.grammar("Нова")
        assertTrue(g.contains("\"стоп\""), g)
        assertTrue(g.contains("\"хватит\""), g)
        assertTrue(g.contains("\"нова\""), g)
        assertTrue(g.trimEnd().endsWith("[unk]\"]") || g.contains("[\"unk\"]"), g)
        assertTrue(StopWords.grammar("Алиса").contains("\"алиса\""))
    }
}
