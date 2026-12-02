package ai.nova.app

import ai.nova.app.voice.NovaVoice
import ai.nova.app.voice.NovaVoiceModels
import ai.nova.app.voice.VoiceFamily
import ai.nova.app.voice.VoiceProcessKey
import ai.nova.core.nlp.Gender
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Field

/**
 * Голос в сборе: голос со своим словарём говорит из пакета, а перезапуск предлагается только при смене
 * словаря. Статический ключ процесса сбрасываем отражением — он живёт на процесс и без этого
 * «запомнил» бы голос из предыдущего теста.
 */
@RunWith(AndroidJUnit4::class)
class NovaVoiceDictTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val models by lazy { NovaVoiceModels(context) }

    @After
    fun resetProcessKey() {
        field().set(null, null)
    }

    private fun field(): Field = NovaVoice::class.java.getDeclaredField("processKey").apply { isAccessible = true }

    private fun setKey(key: VoiceProcessKey?) = field().set(null, key)

    private fun novaVoice(id: String) = NovaVoice(
        models, voiceId = { id }, rate = { 1f }, pitch = { 1f }, volume = { 1f },
        gender = { Gender.FEMININE },
    )

    /** Голос установлен и говорит из своего словаря; звук проверяем настоящим AudioTrack. */
    @Test
    fun novaVoiceSpeaksFromItsOwnDictionary() {
        val id = NovaVoiceModels.VOICES.firstOrNull { it.family == VoiceFamily.NOVA && models.isReady(it.id) }?.id
        org.junit.Assume.assumeTrue("нет скачанного голоса нового поколения", id != null)
        setKey(null)
        val voice = novaVoice(id!!)

        assertFalse("первый голос не требует перезапуска", voice.needsRestart(id))
        assertTrue("голос говорит", runBlocking { voice.speak("Проверка словаря произношения.") })
        assertEquals("в процессе загружен словарь этого голоса", models.processKey(id), NovaVoice.processKey)
        assertEquals(VoiceFamily.NOVA, NovaVoice.processFamily)
        // Ударение из словаря доходит до движка: голос второго поколения его понимает.
        assertTrue("голос не сказал фразу с ударением", runBlocking { voice.speak(ai.nova.core.voice.Stress.apply("Он звонит про каталог")) })
    }

    /** Другой словарь — другой голос: до перезапуска говорим прежним, но не молчим. */
    @Test
    fun otherDictionaryAsksForRestartAndKeepsTalking() {
        val nova = NovaVoiceModels.VOICES.firstOrNull { it.family == VoiceFamily.NOVA && models.isReady(it.id) }?.id
        val piper = NovaVoiceModels.VOICES.firstOrNull { it.family == VoiceFamily.PIPER && models.isReady(it.id) }?.id
        org.junit.Assume.assumeTrue("нужны голоса обоих поколений", nova != null && piper != null)
        setKey(null)
        val voice = novaVoice(nova!!)
        assertTrue(runBlocking { voice.speak("Первый голос.") })
        assertEquals(models.processKey(nova), NovaVoice.processKey)

        // Выбрали классический голос — его словарь в этом процессе не загрузить: предлагаем перезапуск.
        assertTrue("смена словаря требует перезапуска", voice.needsRestart(piper!!))
        assertEquals("до перезапуска говорит голос уже загруженного словаря", nova, voice.playable(piper))

        // А голос на том же словаре перезапуска не требует — даже если это другая модель.
        val sameDict = NovaVoiceModels.VOICES.firstOrNull {
            it.family == VoiceFamily.NOVA && it.id != nova && models.processKey(it.id) == models.processKey(nova)
        }
        if (sameDict != null && models.isReady(sameDict.id)) {
            assertFalse("голос на том же словаре перезапуска не требует", voice.needsRestart(sameDict.id))
            assertTrue("и сразу говорит", runBlocking { voice.speak("Второй голос.", voice = sameDict.id) })
        }
    }

    /** После перезапуска процесса ограничение снимается: любой скачанный голос доступен. */
    @Test
    fun afterRestartAnotherDictionaryIsAllowed() {
        val piper = NovaVoiceModels.VOICES.firstOrNull { it.family == VoiceFamily.PIPER && models.isReady(it.id) }?.id
        org.junit.Assume.assumeTrue("нет скачанного классического голоса", piper != null)
        setKey(VoiceProcessKey(VoiceFamily.NOVA, NovaVoiceModels.NOVA_DICT_VERSION))
        val voice = novaVoice(piper!!)
        assertTrue("пока словарь прежний — перезапуск нужен", voice.needsRestart(piper))
        setKey(null)
        assertFalse("в новом процессе перезапуск не нужен", voice.needsRestart(piper))
    }

    /** У классического голоса словарь лежит внутри архива — отдельного каталога версии нет. */
    @Test
    fun classicVoiceUsesDictionaryFromItsArchive() {
        val piper = NovaVoiceModels.VOICES.firstOrNull { it.family == VoiceFamily.PIPER && models.isReady(it.id) }?.id
        org.junit.Assume.assumeTrue("нет скачанного классического голоса", piper != null)
        val dir = models.espeakData(piper!!)
        assertTrue("словарь классического голоса не найден: $dir", dir.isDirectory)
        assertEquals(VoiceProcessKey.PIPER, models.processKey(piper))
    }
}
