package ai.nova.desktop

import ai.nova.desktop.ui.Changelog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * «Что нового» компьютерной версии: история последних пяти релизов, свежие сверху,
 * и окно открывается только тогда, когда версию действительно обновили.
 */
class DesktopChangelogTest {

    @Test
    fun historyIsCappedAtFiveReleases() {
        assertTrue(Changelog.releases.isNotEmpty())
        assertTrue(Changelog.releases.size <= Changelog.HISTORY)
    }

    @Test
    fun releasesAreNewestFirst() {
        Changelog.releases.zipWithNext().forEach { (newer, older) ->
            assertTrue(compare(newer.version, older.version) > 0, "версии идут от новой к старой: ${newer.version} перед ${older.version}")
        }
        assertEquals(Changelog.releases.first(), Changelog.latest)
    }

    @Test
    fun everyReleaseIsGroupedByTopic() {
        Changelog.releases.forEach { release ->
            assertTrue(release.title.isNotBlank(), "у ${release.version} есть название")
            assertTrue(release.sections.isNotEmpty(), "у ${release.version} есть разделы")
            release.sections.forEach { section ->
                assertTrue(section.title.isNotBlank() && section.items.isNotEmpty(), "раздел «${section.title}» не пустой")
            }
            val titles = release.sections.map { it.title }
            assertEquals(titles.size, titles.distinct().size, "разделы ${release.version} не повторяются")
            release.changes.forEach { change ->
                assertTrue(!change.trimEnd().endsWith("…"), "пункт «$change» дописан до конца, без «…»")
            }
        }
    }

    /** В новостях компьютера не должно быть телефонных изменений и техники. */
    @Test
    fun changesStayAboutTheComputer() {
        val jargon = listOf("JSON", "SDK", "токен", "API", "SHA", "gguf", "max_tokens")
        // Телефон в компьютерных новостях упоминается только по делу — когда речь о связке с ним.
        val phoneOnly = listOf("шторк", "виджет", "SMS", "геонапоминан", "Android")
        Changelog.releases.forEach { release ->
            release.changes.forEach { change ->
                jargon.forEach { word -> assertTrue(!change.contains(word, ignoreCase = true), "в пункте «$change» лишняя техника: $word") }
                // «телефон» в компьютерных новостях допустим только как «связка с телефоном».
                phoneOnly.forEach { word ->
                    assertTrue(!change.contains(word, ignoreCase = true), "в пункте «$change» новость телефона: $word")
                }
            }
        }
    }

    @Test
    fun sinceSkipsVersionsAlreadySeen() {
        val newest = Changelog.releases.first()
        val second = Changelog.releases[1]
        assertEquals(listOf(newest, second), Changelog.since(null), "историю ещё не показывали — текущая и прошлая версия")
        assertEquals(listOf(newest), Changelog.since(second.version), "прошлую версию уже видели — остаётся одна")
        assertEquals(listOf(newest), Changelog.since("0.0.1"), "неизвестная версия — показываем только свежую")
        assertTrue(Changelog.since(newest.version).isEmpty(), "установленную версию повторно не показываем")
    }

    @Test
    fun autoShowOnlyAfterAnUpdate() {
        val newest = Changelog.latest.version
        val second = Changelog.releases[1].version
        assertTrue(Changelog.hasUnseen(newest, ""), "первый запуск — показать есть что")
        assertTrue(Changelog.hasUnseen(newest, second), "версия обновилась — показать есть что")
        assertFalse(Changelog.hasUnseen(newest, newest), "эту версию уже видели")
        assertFalse(Changelog.hasUnseen("dev", ""), "запуск из исходников окно не открывает")
    }

    private fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        return (0 until maxOf(x.size, y.size)).firstNotNullOfOrNull { i ->
            (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).takeIf { it != 0 }
        } ?: 0
    }
}
