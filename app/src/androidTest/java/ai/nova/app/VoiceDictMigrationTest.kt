package ai.nova.app

import ai.nova.app.voice.NovaVoiceModels
import ai.nova.app.voice.VoiceFamily
import ai.nova.app.voice.VoiceProcessKey
import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Словарь произношения переезжает из общего каталога в пакет голоса: человек, у которого голос уже скачан,
 * после обновления не должен увидеть «скачать 63 МБ» и не должен остаться без голоса.
 * Проверяем на настоящей файловой системе телефона (жёсткие ссылки, метка версии), но в своей временной папке.
 */
@RunWith(AndroidJUnit4::class)
class VoiceDictMigrationTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val tmp = File(base.cacheDir, "voice-dict-${System.nanoTime()}")

    /** Подменяем filesDir: настоящие голоса пользователя не трогаем. */
    private fun models(): NovaVoiceModels =
        NovaVoiceModels(object : ContextWrapper(base) {
            override fun getFilesDir(): File = tmp
        })

    private val root get() = File(tmp, "nova-voice")

    private fun write(file: File, bytes: Int) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes) { (it % 251).toByte() })
    }

    /** Старая раскладка: общий словарь лежит отдельно, голос — без своего словаря. */
    private fun legacyLayout() {
        val data = File(root, "dict-nova-${NovaVoiceModels.NOVA_DICT_VERSION}/espeak-ng-data")
        NovaVoiceModels.NOVA_DICT_V1.files.forEachIndexed { i, f -> write(File(data, f.name), 1024 + i) }
        listOf("intonations", "en_dict", "lang/zle/ru").forEach { write(File(data, it), 512) }
        write(File(root, "alena/model.onnx"), 64)
        write(File(root, "alena/model.onnx.json"), 32)
        write(File(root, "alena/tokens.txt"), 16)
    }

    @Test
    fun legacyDictMovesIntoVoicePackage() {
        legacyLayout()
        val m = models()
        assertFalse("до переезда голос считается нескачанным", m.isReady("alena"))

        m.migrateDicts()

        assertTrue("после переезда голос готов", m.isReady("alena"))
        assertEquals(NovaVoiceModels.NOVA_DICT_VERSION, m.dictVersion("alena"))
        assertEquals(m.voice("alena").catalogKey, m.processKey("alena"))
        assertFalse("старый общий каталог убран", File(root, "dict-nova-${NovaVoiceModels.NOVA_DICT_VERSION}").exists())

        // Кэш версии остаётся: следующий голос возьмёт словарь из него, а не из интернета.
        val cached = File(root, "dict-cache/${NovaVoiceModels.NOVA_DICT_VERSION}/espeak-ng-data")
        for (f in NovaVoiceModels.NOVA_DICT_V1.files) {
            val inVoice = File(root, "alena/espeak-ng-data/${f.name}")
            assertTrue("нет файла словаря ${f.name}", inVoice.isFile)
            assertTrue("содержимое словаря ${f.name} испорчено", inVoice.readBytes().contentEquals(File(cached, f.name).readBytes()))
        }
        assertTrue("нет базовых файлов espeak", File(root, "alena/espeak-ng-data/lang/zle/ru").isFile)
    }

    @Test
    fun voiceKeepsItsOwnDictionaryVersion() {
        legacyLayout()
        val m = models()
        m.migrateDicts()
        // Каталог обновил словарь, но голос скачан раньше: он звучит на своём и считается готовым.
        File(root, "alena/espeak-ng-data/.nova-dict").writeText("20250101")
        assertTrue("голос со старым словарём не должен требовать новой загрузки", m.isReady("alena"))
        assertEquals("20250101", m.dictVersion("alena"))
        assertEquals(VoiceProcessKey(VoiceFamily.NOVA, "20250101"), m.processKey("alena"))
    }

    @Test
    fun repeatedMigrationIsSafe() {
        legacyLayout()
        val m = models()
        m.migrateDicts()
        m.migrateDicts()
        assertTrue(m.isReady("alena"))
    }

    @Test
    fun voicesWithoutFilesAreUntouched() {
        legacyLayout()
        val m = models()
        m.migrateDicts()
        // Голоса, которых не скачивали, остаются нескачанными, и словарь им не раскладывается.
        assertFalse(m.isReady("katya"))
        assertFalse(File(root, "katya/espeak-ng-data").exists())
    }
}
