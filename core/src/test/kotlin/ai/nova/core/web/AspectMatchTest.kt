package ai.nova.core.web

import kotlin.test.Test
import kotlin.test.assertEquals

/** Страница про другой аспект того же предмета не должна быть главной. */
class AspectMatchTest {

    @Test
    fun приманкиВышеМест() {
        val question = "На что лучше ловить щуку?"
        val lures = SourceVerifier.aspectMatch(question, "Ловля щуки: как и на что ловить, когда")
        val places = SourceVerifier.aspectMatch(question, "Где ловить щуку: лучшие места и сезон")
        assertEquals(1, lures)
        assertEquals(-1, places)
    }

    @Test
    fun безВопросаАспектНеСчитаем() {
        assertEquals(0, SourceVerifier.aspectMatch("Расскажи о щуке", "Где ловить щуку"))
    }
}
