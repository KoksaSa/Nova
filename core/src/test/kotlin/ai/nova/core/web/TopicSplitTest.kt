package ai.nova.core.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Две темы в одной выдаче: вопрос общий, а страницы про разное.
 *
 * На «какие легионы лояльны императору» поиск приносит и Древний Рим, и Warhammer 40 000.
 * Смешивать их в одном ответе нельзя — лучше спросить.
 */
class TopicSplitTest {

    private fun source(title: String, snippet: String) = WebSource(
        title = title,
        site = "example.org",
        url = "https://example.org/${title.hashCode()}",
        published = null,
        accessed = "2026-01-01",
        snippet = snippet,
    )

    private val roman = listOf(
        source(
            "Список римских легионов",
            "Легион в Древнем Риме состоял из пехотинцев и всадников. Римские легионы служили императору, " +
                "каждый легион имел номер и название, набор вели консулы и легаты.",
        ),
        source(
            "Римский легион — Википедия",
            "Римский легион — основная единица армии Древнего Рима. Легионеры получали жалование, " +
                "служили императору, легат командовал легионом, ветераны получали землю.",
        ),
    )

    private val warhammer = listOf(
        source(
            "Легионы космодесанта | Warhammer 40000 Wiki",
            "Легионы космодесанта созданы Императором, примархи вели легионы, ересь Хоруса расколола " +
                "легионы на лояльные и предательские, Ультрамарины и Имперские Кулаки остались верны.",
        ),
        source(
            "Примарх | Warhammer 40000 Wiki",
            "Примарх — сын Императора, каждый возглавлял свой легион космодесанта, ересь Хоруса " +
                "разделила примархов, лояльные легионы сражались против предателей.",
        ),
    )

    @Test
    fun римИВселеннаяЭтоRaznyeТемы() {
        val topics = EntityResolver.splitTopics(roman + warhammer)
        assertNotNull(topics, "две разные темы не замечены")
        assertEquals(2, topics.size)
    }

    @Test
    fun однаТемаНеДелится() {
        assertNull(EntityResolver.splitTopics(roman + roman), "одна тема распалась на две")
    }

    @Test
    fun малостраницНеСпрашиваем() {
        assertNull(EntityResolver.splitTopics(roman + warhammer.take(1)))
    }
}
