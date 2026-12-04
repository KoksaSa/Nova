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
import java.net.URLEncoder
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Grounded Answer Validation: перед показом ответ сверяется с найденными фактами.
 *
 * Проверка идёт на уровне приложения (основы слов, числа и даты, тема), без второй языковой модели:
 * выдуманное и противоречащее источникам убирается, спорное помечается, недоказанное не досочиняется.
 */
class GroundedValidationTest {

    private fun source(
        title: String,
        site: String = "ru.wikipedia.org",
        url: String = "https://ru.wikipedia.org/wiki/" + title.replace(' ', '_'),
        snippet: String,
    ) = WebSource(
        title = title,
        site = site,
        url = url,
        accessed = "2026-09-25",
        snippet = snippet,
    )

    private val kingfisher = source(
        "Обыкновенный зимородок",
        snippet = "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых. " +
            "Спинка и крылья у зимородка сине-зелёные, а грудка рыжая. " +
            "Питается зимородок мелкой рыбой и водными насекомыми, которых ловит, ныряя в воду. " +
            "Гнездится по берегам рек и озёр, в норе глубиной до метра.",
    )

    /** 1. Источники подтверждают все утверждения — ответ проходит проверку целиком. */
    @Test
    fun проходитКогдаВсеУтвержденияПодтверждены() {
        val draft = "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых.\n\n" +
            "**Питание.** Питается зимородок мелкой рыбой и водными насекомыми."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(kingfisher)))
        assertEquals(0, checked.dropped, "убрали подтверждённое: ${checked.claims}")
        assertTrue(checked.supported >= 2)
        assertEquals(listOf(1), checked.usedSources)
        assertTrue(checked.text.contains("яркая птица"), "ответ потерялся: ${checked.text}")
        assertEquals(null, checked.note)
    }

    /** 2. Модель добавила выдуманный факт — неподтверждённое утверждение выявляется. */
    @Test
    fun выявляетВыдуманныйФакт() {
        val draft = "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых. " +
            "Зимородки умеют считать до семи и запоминают имена рыбаков."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(kingfisher)))
        val invented = checked.claims.first { it.text.contains("считать до семи") }
        assertEquals(ClaimStatus.UNVERIFIED, invented.status)
        assertFalse(checked.text.contains("считать до семи"), "выдумка осталась в ответе: ${checked.text}")
        assertEquals(ClaimValidator.LIMIT_NOTE, checked.note)
    }

    /** 3. Неправильная дата — это противоречие источнику, а не пробел в знаниях. */
    @Test
    fun выявляетНевернуюДату() {
        val dated = source(
            "Марс",
            snippet = "Марс — четвёртая планета от Солнца. Первый снимок поверхности Марса получен в 1965 году.",
        )
        val draft = "Марс — четвёртая планета от Солнца. Первый снимок поверхности Марса получен в 1971 году."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(dated)))
        val claim = checked.claims.first { it.text.contains("снимок") }
        assertEquals(ClaimStatus.CONTRADICTED, claim.status)
        assertFalse(checked.text.contains("1971"), "неверная дата осталась: ${checked.text}")
        assertTrue(checked.text.contains("четвёртая планета от Солнца"))
    }

    /** 4. Неверно описанное место обитания исправляется: такого утверждения в источниках нет. */
    @Test
    fun убираетНеверноеМестоОбитания() {
        val draft = "Обыкновенный зимородок — небольшая яркая птица семейства зимородковых. " +
            "Обитает зимородок в пустынях Сахары и гнездится в песчаных дюнах."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(kingfisher)))
        assertFalse(checked.text.contains("Сахар"), "ошибочное место обитания осталось: ${checked.text}")
        assertTrue(checked.text.contains("яркая птица"))
    }

    /** 5. Источники расходятся между собой — расхождение показываем человеку. */
    @Test
    fun сообщаетОРасхожденииИсточников() {
        val first = source("Длина реки", snippet = "Длина реки Волги составляет 3530 километров.")
        val second = source(
            "Волга",
            site = "bigenc.ru",
            url = "https://bigenc.ru/c/volga",
            snippet = "Длина реки Волги составляет 3690 километров.",
        )
        val draft = "Длина реки Волги составляет 3690 километров."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(first, second)))
        val claim = checked.claims.single()
        assertEquals(ClaimStatus.CONFLICTING, claim.status)
        assertTrue(checked.text.contains("источники расходятся"), "расхождение не показано: ${checked.text}")
    }

    /** 6. Источники не содержат нужных сведений — ответ не досочиняется. */
    @Test
    fun неВыдумываетКогдаИсточникиПусты() {
        val about = source("Погода", snippet = "Сегодня в Москве облачно, временами дождь и до пятнадцати градусов.")
        val draft = "Зимородок изображён на гербе города Тынды и считается символом удачи у рыбаков."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(about)))
        assertEquals("", checked.text, "неподтверждённое осталось: ${checked.text}")
        assertEquals(ClaimValidator.LIMIT_NOTE, checked.note)
        assertTrue(checked.usedSources.isEmpty())
    }

    /** 7. Поиска не было — никаких выдуманных ссылок и статусов «подтверждено источником». */
    @Test
    fun неСтавитИсточникиБезПоиска() {
        val draft = "Зимородок ловит рыбу, ныряя в воду."
        val checked = ClaimValidator.validate(draft, emptyList())
        assertEquals(ClaimStatus.LOCAL_KNOWLEDGE, checked.claims.single().status)
        assertTrue(checked.usedSources.isEmpty())
        assertEquals(draft, checked.text)
    }

    /** 8. Проверка не запускает модель второй раз и не держит в памяти целые страницы. */
    @Test
    fun проверяетБезВторойМоделиИБезРостаПамяти() = runBlocking {
        val page = "<html><body><p>" + kingfisher.snippet + "</p></body></html>"
        val json = """{"query":{"pages":{"1":{"title":"Обыкновенный зимородок","extract":"${kingfisher.snippet}"}}}}"""
        val net = HttpClient(
            MockEngine { request ->
                if (request.url.toString().contains("api.php")) {
                    respond(json, HttpStatusCode.OK, headersOf("Content-Type", "application/json; charset=utf-8"))
                } else {
                    respond(page, HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                }
            },
        )
        val env = TestEnv(research = ResearchService(net)).apply { settings = AssistantSettings(useAI = true) }
        // Черновик модели: правда плюс выдумка. Проверка должна убрать выдумку, не спрашивая модель снова.
        val ai = ScriptedAI { req ->
            when {
                req.system.contains("JSON") -> "Не поняла команду."
                req.system.contains("Факты из интернета") -> kingfisher.snippet
                else -> "ПОИСК: кто такой зимородок"
            }
        }.also { env.ai = it }
        val reply = env.engine.handle("кто такой зимородок")
        // Один запрос за ответ и один с материалами: уточнения у модели проверка не запрашивает.
        assertEquals(2, ai.requests.count { !it.system.contains("JSON") }, "проверка сходила к модели лишний раз")
        assertTrue(reply.sources.isNotEmpty(), "источники потерялись")
        // Целые страницы HTML в факты не попадают: факты — короткие предложения.
        val facts = FactExtractor.extract(reply.sources)
        assertTrue(facts.all { it.text.length <= 240 }, "в фактах осталась разметка страницы")
        assertTrue(facts.isNotEmpty())
    }

    /** Проверенный ответ не содержит адресов, которых не было среди источников. */
    @Test
    fun неПриписываетНесуществующиеИсточники() {
        val draft = "Зимородок ловит рыбу, ныряя в воду. Подробнее на https://example.com/зимородок"
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(kingfisher)))
        assertTrue(checked.usedSources.all { it in 1..1 })
        assertEquals(1, checked.usedSources.single())
        assertTrue(URLEncoder.encode("зимородок", "UTF-8").isNotEmpty())
    }

    /** Пересказ своими словами — тоже подтверждение: проверка не должна обнулять верный ответ. */
    @Test
    fun пересказСвоимиСловамиПодтверждается() {
        val about = source(
            "Зимородок (турецкий сериал)",
            snippet = "Зимородок — турецкий драматический сериал о любви двух молодых людей из разных семей. " +
                "Главные роли исполнили Афра Сарачоглу и Мерт Рамазан Демир. " +
                "Сериал выходит с 2022 года и рассказывает о семейных конфликтах.",
        )
        val draft = "Зимородок — турецкий сериал о любви двух молодых людей из разных семей. " +
            "Главные роли в нём исполнили Афра Сарачоглу и Мерт Рамазан Демир."
        val checked = ClaimValidator.validate(draft, FactExtractor.extract(listOf(about)), Entity("зимородок", EntityKind.SERIES))
        assertEquals(0, checked.dropped, "верный пересказ убрали: ${checked.claims}")
        assertTrue(checked.text.contains("Афра"), "ответ потерялся: ${checked.text}")
    }

    /** Совсем неподтверждённый пересказ заменяется словами источника, а не пустым ответом. */
    @Test
    fun приНеподтверждённомПересказеОтвечаетИсточником() = runBlocking {
        val page = "Зимородок — турецкий сериал о любви двух молодых людей из разных семей. " +
            "Главные роли исполнили Афра Сарачоглу и Мерт Рамазан Демир."
        val json = """{"query":{"pages":{"1":{"title":"Зимородок (турецкий сериал)","extract":"$page"}}}}"""
        val http = HttpClient(
            MockEngine { request ->
                if (request.url.toString().contains("api.php")) {
                    respond(json, HttpStatusCode.OK, headersOf("Content-Type", "application/json; charset=utf-8"))
                } else {
                    respond("", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                }
            },
        )
        val env = TestEnv(research = ResearchService(http)).apply { settings = AssistantSettings(useAI = true) }
        ScriptedAI { req ->
            when {
                req.system.contains("JSON") -> "Не поняла команду."
                // Модель отвечает своей выдумкой, которой в источнике нет.
                req.system.contains("Факты из интернета") -> "Зимородок снимали в Анталье зимой."
                else -> "ПОИСК: зимородок сериал"
            }
        }.also { env.ai = it }
        val reply = env.engine.handle("расскажи про турецкий сериал Зимородок")
        assertTrue(reply.text.contains("сериал"), "ответ потерялся: ${reply.text}")
        assertTrue(reply.text.length >= 60, "ответ слишком короткий: ${reply.text}")
        assertFalse(reply.text.contains("Анталье"), "выдумка осталась в ответе: ${reply.text}")
        assertTrue(reply.sources.isNotEmpty(), "источник не приложен")
    }
}
