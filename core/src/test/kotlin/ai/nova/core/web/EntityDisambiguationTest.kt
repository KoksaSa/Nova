package ai.nova.core.web

import ai.nova.core.ScriptedAI
import ai.nova.core.TestEnv
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.skills.ResearchService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Одно название — разные предметы: птица и турецкий сериал «Зимородок».
 *
 * Предмет определяется до ответа (по формулировке вопроса и по найденным страницам), держится
 * до конца ответа, чужие страницы в материалы не попадают, а при настоящей неоднозначности
 * помощник спрашивает, а не смешивает.
 */
class EntityDisambiguationTest {

    private fun source(title: String, snippet: String, site: String = "ru.wikipedia.org") = WebSource(
        title = title,
        site = site,
        url = "https://$site/wiki/" + title.replace(' ', '_'),
        accessed = "2026-09-25",
        snippet = snippet,
    )

    private val birdOne = source(
        "Обыкновенный зимородок",
        "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых. " +
            "Спинка и крылья у зимородка сине-зелёные, грудка рыжая.",
    )
    private val birdTwo = source(
        "Зимородковые",
        "Зимородковые — семейство птиц отряда ракшеобразных. Птица гнездится в норе по берегам рек.",
    )
    private val seriesOne = source(
        "Зимородок (турецкий сериал)",
        "Зимородок — турецкий сериал, сюжет которого рассказывает о семье Кёклюдже и Ферите. " +
            "Главные роли исполнили Афра Сарачоглу и Мерт Рамазан Демир.",
    )
    private val seriesTwo = source(
        "Зимородок: актёры",
        "В сериале Зимородок снимались Афра Сарачоглу и Мерт Рамазан Демир, режиссёр поставил три сезона.",
    )

    /** 1. «Кто такой зимородок» — ответ только о птице, сериал в источники не попал. */
    @Test
    fun вопросКто2ТолькоПтица() {
        val entity = EntityResolver.resolve("кто такой зимородок", null).known()
        val decision = EntityResolver.decide(entity, listOf(birdOne, birdTwo, seriesOne, seriesTwo), "кто такой зимородок")
        assertEquals(EntityKind.ANIMAL, decision.known().kind)
        val kept = listOf(birdOne, birdTwo, seriesOne, seriesTwo).filter { EntityResolver.matches(decision.known(), it) }
        assertEquals(listOf(birdOne, birdTwo), kept)
    }

    /** 2. «Расскажи про турецкий сериал Зимородок» — только сериал. */
    @Test
    fun вопросПроСериалТолькоСериал() {
        val entity = EntityResolver.resolve("расскажи про турецкий сериал Зимородок", null).known()
        assertEquals(EntityKind.SERIES, entity.kind)
        val all = listOf(birdOne, birdTwo, seriesOne, seriesTwo)
        val kept = all.filter { EntityResolver.matches(entity, it) }
        assertEquals(listOf(seriesOne, seriesTwo), kept)
    }

    /** 3. «Где обитает зимородок» — биология птицы, не сюжет. */
    @Test
    fun вопросГдеОбитаетТолькоБиология() {
        val entity = EntityResolver.resolve("где обитает зимородок", null).known()
        assertEquals(EntityKind.ANIMAL, entity.kind)
        val decision = EntityResolver.decide(entity, listOf(birdOne, birdTwo, seriesOne, seriesTwo), "где обитает зимородок")
        assertEquals(EntityKind.ANIMAL, decision.known().kind)
        val draft = "Зимородок — небольшая яркая птица семейства зимородковых. " +
            "Гнездится птица в норе по берегам рек. Сюжет сериала рассказывает о семье Кёклюдже и Ферите."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(birdOne, birdTwo)), entity)
        assertFalse(checked.text.contains("Кёклюдже"), "сюжет сериала попал в ответ про птицу: ${checked.text}")
        assertTrue(checked.text.contains("птица"))
    }

    /** 4. «Кто играет главные роли в сериале Зимородок» — только актёры сериала. */
    @Test
    fun вопроАктерахТолькоАктерыСериала() {
        val entity = EntityResolver.resolve("кто играет главные роли в сериале Зимородок", null).known()
        assertEquals(EntityKind.SERIES, entity.kind)
        val kept = listOf(birdOne, birdTwo, seriesOne, seriesTwo).filter { EntityResolver.matches(entity, it) }
        assertTrue(kept.containsAll(listOf(seriesOne, seriesTwo)))
        assertTrue(kept.none { it == birdOne || it == birdTwo }, "птицы попали в ответ про сериал")
        val draft = "Главные роли в сериале Зимородок исполнили Афра Сарачоглу и Мерт Рамазан Демир."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(kept), entity)
        assertEquals(ClaimStatus.SUPPORTED, checked.claims.single().status)
    }

    /** 5. «Чем питается зимородок» — питание птицы. */
    @Test
    fun вопроПитанииТолькоПтица() {
        val entity = EntityResolver.resolve("чем питается зимородок", null).known()
        assertEquals(EntityKind.ANIMAL, entity.kind)
        val fish = source(
            "Обыкновенный зимородок",
            "Питается зимородок мелкой рыбой и водными насекомыми, которых ловит, ныряя в воду.",
        )
        val checked = ClaimValidator.validate(
            "Питается зимородок мелкой рыбой и водными насекомыми.",
            FactExtractor.extract(listOf(fish)),
            entity,
        )
        assertEquals(ClaimStatus.SUPPORTED, checked.claims.single().status)
    }

    /** 6. Без подсказки в вопросе и с равными источниками — уточняем, а не смешиваем. */
    @Test
    fun неоднозначностьУточняетсяВопросом() {
        val entity = EntityResolver.resolve("расскажи про зимородка", null).known()
        assertEquals(EntityKind.UNKNOWN, entity.kind)
        val decision = EntityResolver.decide(entity, listOf(birdTwo, seriesOne, seriesTwo, birdOne), "расскажи про зимородка")
        assertTrue(decision is EntityResolver.Resolution.Ambiguous, "неоднозначность не замечена: $decision")
        val options = (decision as EntityResolver.Resolution.Ambiguous).options
        assertEquals(listOf(EntityKind.ANIMAL, EntityKind.SERIES), options)
        val question = EntityResolver.question("Зимородок", options, listOf(birdOne, seriesOne))
        assertTrue(question.contains("птица"), "в вопросе нет птицы: $question")
        assertTrue(question.contains("сериал"), "в вопросе нет сериала: $question")
    }

    /** 7. «А какие у него особенности» — предмет остаётся прежним. */
    @Test
    fun продолжениеДержитПрошлыйПредмет() {
        val first = EntityResolver.resolve("кто такой зимородок", null).known()
        val decision = EntityResolver.decide(first, listOf(birdOne, birdTwo, seriesOne, seriesTwo), "кто такой зимородок")
            .known()
        val next = EntityResolver.resolve("а какие у него особенности", decision).known()
        assertEquals(EntityKind.ANIMAL, next.kind)
        assertTrue(next.fromContext)
    }

    /** 8. Явная смена темы переключает предмет. */
    @Test
    fun явнаяСменаТемыПереключает() {
        val bird = Entity(EntityKind.ANIMAL.let { "зимородок" }, EntityKind.ANIMAL)
        val switched = EntityResolver.resolve("а теперь расскажи про турецкий сериал Зимородок", bird).known()
        assertEquals(EntityKind.SERIES, switched.kind)
        assertFalse(switched.fromContext)
        // Ответ после переключения уже о сериале, биология птицы в него не попадает.
        val checked = ClaimValidator.validate(
            "Сюжет сериала рассказывает о семье Кёклюдже. Птица гнездится в норе по берегам рек.",
            FactExtractor.extract(listOf(seriesOne, seriesTwo)),
            switched,
        )
        assertFalse(checked.text.contains("птица гнездится"), "биология осталась в ответе про сериал: ${checked.text}")
    }

    /** 9. В выдаче смешаны птица и сериал — модель получает только страницы по теме. */
    @Test
    fun смешаннаяВыдачаФильтруетсяПоТеме() = runBlocking {
        val env = envWithMixedResults()
        val ai = ScriptedAI { req ->
            when {
                req.system.contains("JSON") -> "Не поняла команду."
                req.system.contains("Факты из интернета") -> {
                    seen = req.system
                    "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых."
                }
                else -> "ПОИСК: кто такой зимородок"
            }
        }.also { env.ai = it }
        val reply = env.engine.handle("кто такой зимородок")
        assertTrue(reply.text.contains("птица"), "ответ не о птице: ${reply.text}")
        assertFalse(reply.text.contains("сериал", ignoreCase = true), "сериал попал в ответ: ${reply.text}")
        assertTrue(seen?.contains("сериал", ignoreCase = true) != true, "сериал попал в материалы модели")
        assertTrue(reply.sources.isNotEmpty())
    }

    /** 10. Длинный ответ не уезжает на другую сущность посреди текста. */
    @Test
    fun длинныйОтветНеМеняетТему() {
        val entity = Entity("зимородок", EntityKind.ANIMAL)
        val draft = "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых.\n\n" +
            "**Внешний вид.** Спинка и крылья у зимородка сине-зелёные, грудка рыжая.\n\n" +
            "**Образ жизни.** Птица гнездится в норе по берегам рек.\n\n" +
            "**Сериал.** Сюжет сериала рассказывает о семье Кёклюдже, главные роли исполнили актёры."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(birdOne, birdTwo)), entity)
        assertFalse(checked.text.contains("Кёклюдже"), "тема уехала: ${checked.text}")
        assertFalse(checked.text.contains("актеры") || checked.text.contains("актёры"))
        assertTrue(checked.text.contains("птица"))
        assertTrue(checked.text.contains("сине-зелёные"))
    }

    /** Неоднозначность доходит до человека вопросом, а ответ на него ведёт к выбранной теме. */
    @Test
    fun уточняющийВопросИОтветНаНего() = runBlocking {
        // Википедия молчит, а короткие ответы приносят по две страницы каждой темы: 2 на 2.
        val ddg = """{"RelatedTopics":[""" +
            """{"Text":"Обыкновенный зимородок — небольшая яркая птица, которая гнездится у воды.","FirstURL":"https://wiki.example/bird1"},""" +
            """{"Text":"Зимородковые — семейство птиц, в которое входит эта птица.","FirstURL":"https://wiki.example/bird2"},""" +
            """{"Text":"Зимородок — турецкий сериал, сюжет о семье Кёклюдже.","FirstURL":"https://wiki.example/series1"},""" +
            """{"Text":"В сериале Зимородок главные роли исполнили известные актёры.","FirstURL":"https://wiki.example/series2"}""" +
            """]}"""
        // Википедия отдаёт страницу о сериале, короткие ответы — две страницы о птице и одну о сериале.
        val wiki = """{"query":{"pages":{"1":{"title":"Зимородок (турецкий сериал)",""" +
            """"extract":"Зимородок — турецкий сериал, сюжет о семье Кёклюдже."}}}}"""
        val http = HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                when {
                    url.contains("api.php") -> respond(
                        wiki,
                        HttpStatusCode.OK,
                        headersOf("Content-Type", "application/json; charset=utf-8"),
                    )
                    url.contains("duckduckgo") -> respond(
                        ddg,
                        HttpStatusCode.OK,
                        headersOf("Content-Type", "application/json; charset=utf-8"),
                    )
                    else -> respond("", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                }
            },
        )
        val env = TestEnv(research = ResearchService(http)).apply { settings = AssistantSettings(useAI = true) }
        val ai = ScriptedAI { req ->
            when {
                req.system.contains("JSON") -> "Не поняла команду."
                req.system.contains("Факты из интернета") -> "Обыкновенный зимородок — небольшая яркая птица."
                else -> "ПОИСК: зимородок"
            }
        }.also { env.ai = it }
        val question = env.engine.handle("расскажи про зимородка")
        assertTrue(question.text.contains("Уточните"), "вместо вопроса получено: ${question.text}")
        assertTrue(question.text.contains("птица") && question.text.contains("сериал"), question.text)
        // Человек выбрал птицу — дальше разговор только о ней.
        val reply = env.engine.handle("птицу")
        assertTrue(reply.text.contains("птица"), "ответ не о птице: ${reply.text}")
        assertFalse(reply.text.contains("сериал", ignoreCase = true), "тема не удержана: ${reply.text}")
    }

    /** Окружение с подменённой сетью: страницы и про птицу, и про сериал. */
    private fun envWithMixedResults(): TestEnv {
        val birdPage = "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых. " +
            "Птица гнездится в норе по берегам рек."
        val seriesPage = "Зимородок — турецкий сериал, сюжет о семье Кёклюдже и Ферите, главные роли у актёров."
        val wikiJson = """{"query":{"pages":{"1":{"title":"Обыкновенный зимородок","extract":"$birdPage"}}}}"""
        val ddgJson = """{"AbstractText":"$seriesPage","AbstractSource":"Кинопоиск",""" +
            """"AbstractURL":"https://www.kinopoisk.ru/series/1/","RelatedTopics":[]}"""
        val http = HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                when {
                    url.contains("api.php") -> respond(
                        wikiJson,
                        HttpStatusCode.OK,
                        headersOf("Content-Type", "application/json; charset=utf-8"),
                    )
                    url.contains("duckduckgo") -> respond(
                        ddgJson,
                        HttpStatusCode.OK,
                        headersOf("Content-Type", "application/json; charset=utf-8"),
                    )
                    else -> respond("", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                }
            },
        )
        return TestEnv(research = ResearchService(http)).apply { settings = AssistantSettings(useAI = true) }
    }

    private companion object {
        /** Системный промпт, с которым модель получила материалы: по нему видно, что до неё дошло. */
        var seen: String? = null
    }

    private fun EntityResolver.Resolution.known() = (this as EntityResolver.Resolution.Known).entity
}
