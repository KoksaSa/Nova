package ai.nova.app

import ai.nova.app.voice.NovaVoiceModels
import ai.nova.app.voice.VoiceFamily
import ai.nova.app.voice.VoiceProcessKey
import ai.nova.core.voice.Stress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Каталог голосов: словарь произношения — часть пакета голоса, версии закреплены, а по ключу процесса
 * видно, когда нужен перезапуск.
 */
class VoiceCatalogTest {

    private val pinned = Regex("""(resolve|/espeak-ng-data)/[0-9a-f]{7,40}/|/espeak-ng-data/[0-9a-f]{40}/""")

    @Test
    fun `у новых голосов свой словарь, у классических его нет`() {
        for (v in NovaVoiceModels.VOICES) {
            when (v.family) {
                VoiceFamily.NOVA -> {
                    assertEquals(NovaVoiceModels.NOVA_DICT_V1, v.dict, "голос ${v.id}: словарь должен быть закреплён за голосом")
                    assertTrue(v.dict!!.files.isNotEmpty(), "голос ${v.id}: пустой словарь")
                }
                VoiceFamily.PIPER -> assertNull(v.dict, "голос ${v.id}: словарь лежит в архиве")
            }
        }
    }

    @Test
    fun `версия словаря совпадает с закреплённой`() {
        assertEquals(NovaVoiceModels.NOVA_DICT_VERSION, NovaVoiceModels.NOVA_DICT_V1.version)
        assertTrue(NovaVoiceModels.NOVA_DICT_V1.note.isNotBlank(), "не написано, что даёт словарь")
    }

    @Test
    fun `файлы словаря закреплены и посчитаны`() {
        val dict = NovaVoiceModels.NOVA_DICT_V1
        assertEquals(dict.files.map { it.name }.distinct().size, dict.files.size, "имена файлов словаря повторяются")
        for (f in dict.files) {
            assertTrue(Regex("""[0-9a-f]{64}""").matches(f.sha256), "файл ${f.name}: контрольная сумма не посчитана")
            assertTrue(f.bytes > 0, "файл ${f.name}: размер неизвестен")
            assertTrue(pinned.containsMatchIn(f.url), "файл ${f.name}: адрес не закреплён за версией — ${f.url}")
        }
        assertEquals(dict.files.sumOf { it.bytes }, dict.bytes)
    }

    @Test
    fun `у каждого голоса свои файлы и понятный адрес`() {
        assertEquals(NovaVoiceModels.VOICES.map { it.id }.distinct().size, NovaVoiceModels.VOICES.size, "id голосов повторяются")
        for (v in NovaVoiceModels.VOICES) {
            assertTrue(v.files.isNotEmpty(), "голос ${v.id}: нечего скачивать")
            for (f in v.files) {
                assertTrue(Regex("""[0-9a-f]{64}""").matches(f.sha256), "голос ${v.id}, файл ${f.name}: сумма не посчитана")
                assertTrue(f.url.startsWith("https://"), "голос ${v.id}: адрес без https")
            }
        }
    }

    @Test
    fun `ключ процесса различает семейство и версию словаря`() {
        val nova = NovaVoiceModels.VOICES.filter { it.family == VoiceFamily.NOVA }
        val piper = NovaVoiceModels.VOICES.filter { it.family == VoiceFamily.PIPER }
        assertTrue(nova.map { it.catalogKey }.distinct().size == 1, "голоса на одном словаре — один процесс")
        assertTrue(piper.all { it.catalogKey == VoiceProcessKey.PIPER }, "классические голоса делят свой словарь")
        assertNotEquals(nova.first().catalogKey, piper.first().catalogKey, "разные семейства — нужен перезапуск")
        val next = VoiceProcessKey(VoiceFamily.NOVA, "v2")
        assertNotEquals(nova.first().catalogKey, next, "другая версия словаря — тоже перезапуск")
        assertNotEquals(VoiceProcessKey(VoiceFamily.NOVA, null), nova.first().catalogKey, "голос без словаря не равен голосу со словарём")
    }

    @Test
    fun `имена всех голосов есть в словаре ударений`() {
        val missing = NovaVoiceModels.VOICES.filterNot { v -> Stress.apply(v.title).any { it == Stress.MARK } }
        assertTrue(missing.isEmpty(), "нет ударения: ${missing.joinToString { it.title }}")
    }
}
