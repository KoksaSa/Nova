package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.shopping.Marketplace
import ai.nova.core.shopping.MarketplaceResult
import ai.nova.core.shopping.ShoppingProduct
import ai.nova.core.shopping.ShoppingQuery
import ai.nova.core.shopping.ShoppingRanking
import ai.nova.core.shopping.ShoppingSearchResult
import ai.nova.core.skills.Cuisine
import ai.nova.core.skills.SkillCommand
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.SkillPhrases
import ai.nova.core.skills.Skills
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Вечерние ошибки 26 ноября: вежливость съедала просьбу, «найди отвёртку» уходило в Википедию, «худи» превращалось в чехол. */
class HotfixVoice31Test {

    private val today = LocalDate.of(2026, 11, 26)

    /** Площадка, которая помнит запросы и отдаёт один товар — этого хватает, чтобы увидеть разбор фразы. */
    private class ShopHost(private val title: String = "Худи oversize") : SkillHost {
        val queries = ArrayList<ShoppingQuery>()

        override fun shoppingMarketplaces(): Set<Marketplace> = Marketplace.entries.toSet()

        override suspend fun searchProducts(query: ShoppingQuery): ShoppingSearchResult {
            queries += query
            val product = ShoppingProduct(
                id = "1", marketplace = Marketplace.WB, title = title, price = 2500, rating = 4.6, reviews = 100,
                url = "https://www.wildberries.ru/catalog/1/detail.aspx", sizes = listOf("50", "52", "54", "56"),
            )
            return ShoppingSearchResult(query, listOf(MarketplaceResult(Marketplace.WB, products = listOf(product))), listOf(product))
        }

        override suspend fun addToCart(product: ShoppingProduct, size: String?, quantity: Int) = null
        override suspend fun addToShoppingList(product: ShoppingProduct) = true
        override suspend fun openShoppingUrl(url: String) = true
    }

    private fun shopEnv(host: ShopHost) = TestEnv(skillsFactory = { t -> Skills(host, null, t) })
        .apply { settings = AssistantSettings(useAI = false) }

    @Test
    fun `вежливая просьба не меняет характер`() = runTest {
        assertNull(Persona.switch("будь добра найди рецепт лагмана"))
        assertNull(Persona.switch("будь добр, включи музыку"))
        // Чистая смена характера работает как раньше.
        assertEquals(Persona.CARING, Persona.switch("будь помягче"))
        assertEquals(Persona.BUSINESS, Persona.switch("будь деловой"))
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        assertTrue(!e.engine.handle("будь добра найди рецепт лагмана").text.startsWith("Хорошо, буду помягче"))
    }

    @Test
    fun `ингредиенты для блюда это рецепт, а не поиск в интернете`() {
        assertTrue(Cuisine.ask("найди ингредиенты для лагмана")?.dish.orEmpty().startsWith("лагман"))
        assertTrue(Cuisine.ask("продукты для лагмана")?.dish.orEmpty().startsWith("лагман"))
        assertTrue(Cuisine.ask("ингредиенты для лагмана")?.dish.orEmpty().startsWith("лагман"))
    }

    @Test
    fun `просьба найти песни исполнителя попадает в музыку`() {
        val cmd = SkillPhrases.parse("найди песни кай метов", today)
        assertIs<SkillCommand.MusicPlay>(cmd, "$cmd")
        assertTrue(cmd.query.orEmpty().contains("кай метов"), "${cmd.query}")
    }

    @Test
    fun `открой расходы показывает итог, а не пустой поиск`() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        val reply = e.engine.handle("открой расходы").text
        assertTrue(!reply.contains("Ничего не нашла", ignoreCase = true), reply)
    }

    @Test
    fun `фраза про магазины разбирается как поиск товара`() {
        val cmd = SkillPhrases.parse("найди в магазинах фигурки по вархаммеру", today)
        assertIs<SkillCommand.Shopping>(cmd, "$cmd")
        assertEquals("фигурки по вархаммеру", cmd.query.text)
    }

    @Test
    fun `покупки идут в магазин, а не в задачи и заметки`() = runTest {
        // Фразы того же вида, что «купить фигурки warhammer»: раньше они становились задачей или заметкой.
        val phrases = listOf(
            "купить фигурки warhammer" to "фигурки warhammer",
            "купи фигурки по вархаммеру" to "фигурки по вархаммеру",
            "купи настольную игру вархаммер" to "настольную игру вархаммер",
            "купи конструктор лего" to "конструктор лего",
            "найди наушники" to "наушники",
            "поищи статуэтку" to "статуэтку",
            "где купить коляску" to "коляску",
            "закажи чехол на айфон" to "чехол на айфон",
            "хочу духи до 3000" to "духи",
            "купи подарок маме" to "подарок маме",
        )
        for ((phrase, expected) in phrases) {
            val cmd = SkillPhrases.parse(phrase, today)
            assertIs<SkillCommand.Shopping>(cmd, "$phrase → $cmd")
            assertEquals(expected, cmd.query.text, phrase)
        }
        // И движок отвечает про товар, а не «добавила задачу» / «сохранить как заметку».
        for ((phrase, _) in phrases) {
            val host = ShopHost(title = "Фигурки Warhammer Space Marines")
            val reply = shopEnv(host).engine.handle(phrase).text
            assertTrue(!reply.contains("задачу", ignoreCase = true), "$phrase → $reply")
            assertTrue(!reply.contains("заметку", ignoreCase = true), "$phrase → $reply")
            assertEquals(1, host.queries.size, "$phrase → ${host.queries}")
        }
    }

    @Test
    fun `размер словами больше не переспрашивается`() = runTest {
        // «Помоги найти толстовку пятьдесят шестого размера» — размер сказан, значит вопрос лишний.
        val said = SkillPhrases.parse("помоги найти толстовку пятьдесят шестого размера", today)
        assertIs<SkillCommand.Shopping>(said, "$said")
        assertEquals("56", said.query.size)
        assertEquals("толстовку", said.query.text)

        val shoes = SkillPhrases.parse("ищу кроссовки пятьдесят второго размера", today)
        assertIs<SkillCommand.Shopping>(shoes, "$shoes")
        assertEquals("52", shoes.query.size)
        assertEquals("кроссовки", shoes.query.text)

        // Ответ на «Какой размер нужен?» — тоже словами, и больше не спрашивает второй раз.
        for (answer in listOf("56", "пятьдесят шесть", "пятьдесят шестого", "пятьдесят шестого размера")) {
            val host = ShopHost()
            val e = shopEnv(host)
            val question = e.engine.handle("хочу худи").text
            assertTrue(question.contains("размер", ignoreCase = true), question)
            val reply = e.engine.handle(answer).text
            assertTrue(!reply.contains("размер", ignoreCase = true), "$answer → $reply")
            assertEquals("56", host.queries.single().size, answer)
            assertEquals("худи", host.queries.single().text, answer)
        }
    }

    @Test
    fun `чужой товар не выдаётся за лучший`() {
        val hoodie = ShoppingProduct(id = "1", marketplace = Marketplace.WB, title = "Худи oversize", price = 2500, url = "https://www.wildberries.ru/catalog/1/detail.aspx")
        val case = ShoppingProduct(id = "2", marketplace = Marketplace.WB, title = "Чехол на A56 5G кот Samsung", price = 400, url = "https://www.wildberries.ru/catalog/2/detail.aspx")
        val sneakers = ShoppingProduct(id = "3", marketplace = Marketplace.WB, title = "Кеды Puma Rebound", price = 4599, url = "https://www.wildberries.ru/catalog/3/detail.aspx")
        val hoodies = ShoppingRanking.best(listOf(hoodie, case), ShoppingQuery(text = "худи 56", category = ai.nova.core.shopping.ShoppingCategory.CLOTHES))
        assertEquals(listOf("Худи oversize"), hoodies.map { it.title })
        // Синоним с той же полки не отбрасываем: «кроссовки» → «кеды».
        val shoes = ShoppingRanking.best(listOf(sneakers, case), ShoppingQuery(text = "кроссовки", category = ai.nova.core.shopping.ShoppingCategory.SHOES))
        assertEquals(listOf("Кеды Puma Rebound"), shoes.map { it.title })
    }
}
