package ai.nova.core.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Вслух — то, что человек видит в чате: без служебных пометок и без «14 грамм до н.э.». */
class SpeechFixesTest {

    @Test
    fun годыДоНашейЭрыЧитаютсяГодами() {
        val spoken = SpeechText.forSpeech("Легион был отправлен в Африку в 14 г. до н.э. и стоял там.")
        assertTrue(spoken.contains("году до нашей эры"), spoken)
        assertFalse(spoken.contains("грамм"), spoken)
    }

    @Test
    fun служебныеПометкиНеЧитаются() {
        val spoken = SpeechText.forSpeech("[текст] Места обитания: озера и реки.")
        assertFalse(spoken.contains("текст"), spoken)
        assertTrue(spoken.startsWith("Места обитания"), spoken)
    }

    @Test
    fun процентыНеПоявляютсяИзНиоткуда() {
        val spoken = SpeechText.forSpeech("Windows 11 — последняя версия.")
        assertFalse(spoken.contains("процент"), spoken)
        assertEquals("Windows одиннадцать — последняя версия.", spoken)
    }
}
