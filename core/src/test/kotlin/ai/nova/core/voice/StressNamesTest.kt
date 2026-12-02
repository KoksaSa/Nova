package ai.nova.core.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Словарь ударений: имена, которых нет в espeak-ng, и падежные формы, которые парадигма не описывает. */
class StressNamesTest {

    private fun stressed(word: String) = word.any { it == Stress.MARK }

    @Test
    fun `имена каталога голосов расставлены`() {
        // Ровно те имена, что показаны в настройках: их голос читает первым делом.
        val names = listOf("Алёна", "Катя", "Вера", "Лиза", "Антон", "Глеб", "Игорь", "Ирина", "Денис", "Дмитрий", "Руслан")
        for (name in names) {
            val out = Stress.apply(name)
            assertTrue(stressed(out), "нет ударения: $name → $out")
            assertEquals(name, Stress.strip(out), "слово изменилось: $name → $out")
        }
    }

    @Test
    fun `современные имена расставлены`() {
        val names = listOf(
            "Марк", "Ян", "Мирон", "Гордей", "Богдан", "Ратмир", "Демид", "Платон", "Захар", "Назар", "Макар",
            "Родион", "Всеволод", "Елисей", "Савелий", "Мирослав", "Ерофей", "Игнат",
            "Марина", "Лена", "Ася", "Агата", "Аделина", "Василиса", "Злата", "Мирослава", "Камилла",
            "Регина", "Снежана", "Таисия", "Эмилия", "Ясмина", "Дарина", "Есения", "Аглая", "Инна",
        )
        val missing = names.filterNot { stressed(Stress.apply(it)) }
        assertTrue(missing.isEmpty(), "нет ударения: ${missing.joinToString()}")
    }

    @Test
    fun `мягкие имена склоняются`() {
        // Парадигмы «/м» и «/а» такие слова не описывают — формы прописаны руками.
        val forms = mapOf(
            "Игоря" to "И\u0301горя", "Игорем" to "И\u0301горем",
            "Льва" to "Льв\u0430\u0301", "Львом" to "Льв\u043e\u0301м",
        )
        for ((form, expect) in forms) {
            assertEquals(expect, Stress.apply(form), "форма «$form»")
        }
    }

    @Test
    fun `незнакомое слово не трогаем`() {
        assertEquals("квазар", Stress.apply("квазар"))
    }

    @Test
    fun `уже расставленное не дублируется`() {
        val once = Stress.apply("Глеб")
        assertEquals(once, Stress.apply(once))
        assertEquals(1, once.count { it == Stress.MARK })
    }

    @Test
    fun `свои ударения главнее встроенных`() {
        // Пользователь поставил ударение на другой слог — берём его, а не встроенный словарь.
        val out = Stress.apply("Мирон", mapOf("мирон" to "мир\u043e\u0301н"))
        assertEquals("мир\u043e\u0301н", out.lowercase())
    }

    @Test
    fun `в словаре нет слов без ударения`() {
        // Слово без «+» перед гласной молча не работает: так «И+горь» однажды осталось без ударения.
        assertTrue(Stress.broken.isEmpty(), "без ударения: ${Stress.broken.joinToString()}")
    }
}
