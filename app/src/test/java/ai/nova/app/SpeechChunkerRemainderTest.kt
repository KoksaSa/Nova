package ai.nova.app

import ai.nova.app.voice.SpeechChunker
import kotlin.test.Test
import kotlin.test.assertEquals

/** Готовый ответ не читается второй раз: пока модель печатала, он уже почти весь прозвучал. */
class SpeechChunkerRemainderTest {

    private val answer = "Щука любит прибрежные места с небольшим течением. Приманкой может быть " +
        "вращающаяся блесна, воблер или джиг. Лучше ловить на зорях."

    @Test
    fun прозвучавшийЧерновикНеПовторяется() {
        val draft = "Золотце, щука — отличный вопрос. $answer [текст] Поэтому нужно знать, где она обитает."
        assertEquals("", SpeechChunker.remainder(answer, draft))
    }

    @Test
    fun недоговоренноеДоговаривается() {
        val said = "Щука любит прибрежные места с небольшим течением."
        assertEquals(
            "Приманкой может быть вращающаяся блесна, воблер или джиг. Лучше ловить на зорях.",
            SpeechChunker.remainder(answer, said),
        )
    }
}
