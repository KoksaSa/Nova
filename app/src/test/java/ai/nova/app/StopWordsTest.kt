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
}
