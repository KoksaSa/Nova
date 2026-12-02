package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * «Что ты умеешь» голосом — короткий список категорий, а не стена примеров,
 * и подробный ответ только на названную категорию.
 */
class CapabilitiesTest {

    private val p = LocalCommandParser()
    private fun plan(text: String) = p.parse(text, NOW, ZONE)

    /** Ответ на вопрос «О чём рассказать подробнее?»: меню было только что. */
    private fun afterMenu(text: String): String? {
        p.parse("что ты умеешь", NOW, ZONE)
        return p.parse(text, NOW.plusSeconds(10), ZONE)?.reply
    }

    @Test fun menuListsCategoriesAndAsksWhatToTell() {
        val reply = plan("что ты умеешь")!!.reply
        listOf("без интернета", "записи", "напоминания", "будильники", "деньги", "поиск", "телефон", "маршруты", "погода", "здоровье", "сказки")
            .forEach { assertTrue(reply.lowercase().contains(it), "$it: $reply") }
        assertTrue(reply.endsWith("О чём рассказать подробнее?"), reply)
        // Категории — отдельными строками: на слух это паузы, глазами — список, а не абзац.
        assertTrue(reply.lines().size >= 9, reply)
        // Никакой стены примеров команд: меню — одна-две фразы.
        assertTrue(reply.length < 400, "меню слишком длинное: ${reply.length}")
        assertFalse(reply.contains("Примеры команд"), reply)
    }

    @Test fun menuUnderstandsTheWordsPeopleUse() {
        // Так спрашивают на самом деле — в том числе о Нове в третьем лице.
        listOf(
            "что ты умеешь", "что умеет нова", "что умеет Нова?", "ну что ты умеешь?", "расскажи, что ты умеешь",
            "скажи что ты умеешь", "что ты умеешь делать", "а что ты можешь", "какие у тебя возможности",
            "какие ещё возможности", "твои возможности", "другие возможности", "помощь", "вернись к списку",
        ).forEach { assertTrue(Capabilities.isMenuRequest(it), it) }
        // А это — обычные просьбы: их не превращаем в рассказ о себе.
        listOf("что ты можешь приготовить на ужин", "включи музыку", "расскажи про новости", "что может нова приготовить")
            .forEach { assertFalse(Capabilities.isMenuRequest(it), it) }
    }

    @Test fun detailsOnlyTheNamedCategory() {
        val search = plan("о твоих возможностях с поиском")!!.reply
        assertTrue(search.startsWith("Поиск."), search)
        listOf("песни", "видео", "интернет", "рецепт", "товар", "записях").forEach { assertTrue(search.contains(it), "$it: $search") }
        assertTrue(search.contains("Настройки") || search.contains("настройках"), search)
        // Приложения названы: «ищу в чём-то» — не ответ, человек хочет слышать, где именно ищу.
        listOf("Яндекс Музыке", "YouTube", "Rutube").forEach { assertTrue(search.contains(it), "$it: $search") }
        // Подробный ответ тоже не превращается в стену: две-три фразы, а не весь список команд.
        assertTrue(search.length < 400, "ответ по категории слишком длинный: ${search.length}")
        // Одна тема — не весь список возможностей.
        assertFalse(search.contains("будильник"), search)
        assertFalse(search.contains("Погода"), search)

        val money = plan("расскажи подробнее про деньги")!!.reply
        assertTrue(money.startsWith("Деньги"), money)
        assertTrue(money.contains("траты"), money)
        assertFalse(money.contains("сказк"), money)
    }

    @Test fun everyCategoryIsReachableByItsName() {
        // Ответ на «О чём рассказать подробнее?» — просто название категории.
        val follow = mapOf(
            "о поиске" to "Поиск", "про музыку" to "Поиск", "о будильниках" to "Записи",
            "о тратах" to "Деньги", "о телефоне" to "Телефон", "о маршрутах" to "Маршруты",
            "о погоде" to "Погода", "о здоровье" to "Здоровье", "о сказках" to "Разговор",
            "нет, лучше про деньги" to "Деньги",
        )
        assertTrue(plan("а какие ещё возможности")!!.reply.contains("О чём рассказать подробнее"))
        // Без меню короткое «про погоду» — это прогноз, его не перехватываем.
        assertNull(p.parse("про погоду", NOW.plusSeconds(600), ZONE)?.reply?.takeIf { it.startsWith("Погода") })
        follow.forEach { (ask, expected) ->
            val reply = afterMenu(ask)
            assertTrue(reply != null && reply.startsWith(expected), "$ask → $reply")
        }
    }

    @Test fun userCanChangeMindBetweenCategories() {
        val first = afterMenu("а про маршруты")!!
        assertTrue(first.startsWith("Маршруты"), first)
        val second = p.parse("а про погоду?", NOW.plusSeconds(20), ZONE)!!.reply
        assertTrue(second.startsWith("Погода"), second)
        assertTrue(second.contains("О чём") || second.contains("другую категорию"), second)
    }

    @Test fun commandsAndTopicsAreNotHijacked() {
        // Обычная команда, в которой есть слово «возможность», — не вопрос о нас.
        assertFalse(plan("добавь к идее холодильника возможность сканировать штрихкоды")!!.reply.contains("О чём рассказать"))
        assertFalse(Capabilities.isMenuRequest("включи музыку"))
        assertFalse(Capabilities.isMenuRequest("расскажи про новости"))
        assertNull(Capabilities.answer("расскажи про новости"))
        assertNull(Capabilities.answer("включи музыку"))
        assertFalse(plan("расскажи про новости")?.reply?.contains("О чём рассказать подробнее") == true)
        // Команды и вопросы о своих данных уходят дальше, в навыки: локальный парсер их не перехватывает.
        listOf("сколько я потратил вчера", "включи музыку", "напомни позвонить маме в 8").forEach {
            assertTrue(plan(it)?.reply?.contains("О чём рассказать") != true, it)
        }
    }

    @Test fun enginePassesTheAnswerThrough() = runTest {
        val env = TestEnv()
        val menu = env.engine.handle("что ты умеешь").text
        assertTrue(menu.contains("О чём рассказать подробнее?"), menu)
        // «Что умеет Нова?» — тот же ответ, а не поиск в интернете и не заметка.
        assertTrue(env.engine.handle("что умеет нова").text.contains("О чём рассказать подробнее?"))
        val search = env.engine.handle("о твоих возможностях с поиском").text
        assertTrue(search.startsWith("Поиск"), search)
        assertFalse(search.contains("будильник"), search)
    }

    private companion object {
        val NOW: java.time.Instant = java.time.Instant.parse("2026-09-25T09:00:00Z")
        val ZONE: java.time.ZoneId = java.time.ZoneId.of("Europe/Moscow")
    }
}
