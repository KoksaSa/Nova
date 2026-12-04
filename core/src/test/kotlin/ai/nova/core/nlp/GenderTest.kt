package ai.nova.core.nlp

import kotlin.test.Test
import kotlin.test.assertEquals

/** Род имени: приветствие перед именем не должно перекрывать женское имя. */
class GenderTest {
    @Test
    fun ordinaryNamesKeepGender() {
        assertEquals(Gender.FEMININE, Gender.ofAssistant("Нова"))
        assertEquals(Gender.FEMININE, Gender.ofAssistant("Астра"))
        assertEquals(Gender.MASCULINE, Gender.ofAssistant("Джарвис"))
        assertEquals(Gender.NEUTRAL, Gender.of("Саня"))
        // Для ассистента неоднозначное имя по умолчанию считается женским, как «Нова».
        assertEquals(Gender.FEMININE, Gender.ofAssistant("Саня"))
    }

    @Test
    fun greetingBeforeNameIsSkipped() {
        assertEquals(Gender.FEMININE, Gender.ofAssistant("Привет Астра"))
        assertEquals(Gender.FEMININE, Gender.ofAssistant("Привет, Астра"))
        assertEquals(Gender.MASCULINE, Gender.ofAssistant("Привет Джарвис"))
        assertEquals(Gender.FEMININE, Gender.ofAssistant("Доброе утро Астра"))
    }
}
