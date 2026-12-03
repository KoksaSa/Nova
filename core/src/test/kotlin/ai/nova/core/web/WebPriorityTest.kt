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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Локальная модель — мозг помощника, интернет — подспорье.
 *
 * Проверяем порядок: сначала модель отвечает своими знаниями, и только если она попросила поиск
 * (или честно не знает) — идёт запрос в сеть. Раньше поиск запускался до модели на каждом вопросе о мире.
 */
class WebPriorityTest {

    /** Сеть-счётчик: любое обращение к интернету увеличивает счётчик. */
    private class Net(text: String = "Курс доллара — 90 рублей.") {
        val hits = AtomicInteger()
        private val answer = """{"query":{"pages":{"1":{"title":"Справка","extract":"$text"}}}}"""
        val http = HttpClient(
            MockEngine { _ ->
                hits.incrementAndGet()
                respond(answer, HttpStatusCode.OK, headersOf("Content-Type", "application/json; charset=utf-8"))
            },
        )
    }

    private fun env(net: Net) = TestEnv(research = ResearchService(net.http)).apply {
        settings = AssistantSettings(useAI = true)
    }

    /** Обычный вопрос: модель знает ответ — в интернет не ходим вообще. */
    @Test
    fun answersByItselfWithoutInternet() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Небо голубое из-за рассеяния света."
        }.also { env.ai = it }
        val reply = env.engine.handle("почему небо голубое")
        assertTrue(reply.text.contains("рассеяния"), "ответ модели потерялся: ${reply.text}")
        assertEquals(0, net.hits.get(), "с обычным вопросом Нова ушла в интернет")
        assertTrue(ai.requests.none { it.system.contains("Факты из интернета") }, "в промпт подмешали поиск")
    }

    /** Модель сама попросила поиск — только тогда идём в сеть и отвечаем уже по материалам. */
    @Test
    fun searchesWhenModelAsks() = runBlocking {
        val net = Net("Windows 11 — последняя версия, выпущена 5 октября 2021 года.")
        val env = env(net)
        val ai = ScriptedAI { req ->
            when {
                req.system.contains("JSON") -> "Не поняла команду."
                req.system.contains("Факты из интернета") -> "Windows одиннадцать — последняя версия."
                else -> "ПОИСК: последняя версия Windows"
            }
        }.also { env.ai = it }
        val reply = env.engine.handle("какая последняя версия Windows")
        assertTrue(net.hits.get() > 0, "модель попросила поиск, а запроса не было: ${reply.text}")
        assertTrue(ai.requests.any { it.system.contains("Факты из интернета") }, "материалы до модели не дошли")
        assertTrue(reply.text.contains("Windows"), "ответ по материалам потерялся: ${reply.text}")
        assertTrue(!reply.text.contains("ПОИСК"), "служебная строка осталась в ответе: ${reply.text}")
    }

    /**
     * «Кто такой …» — модель отвечает сама: сверка по источникам на каждый такой вопрос стоила
     * человеку полуминуты ожидания. Проверка осталась там, где она нужна, — в режиме «С проверкой».
     */
    @Test
    fun entityQuestionIsAnsweredByModelItself() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Зимородок — небольшая яркая птица."
        }.also { env.ai = it }
        val reply = env.engine.handle("кто такой зимородок")
        assertEquals(0, net.hits.get(), "на обычный вопрос о мире снова ушли в интернет")
        assertTrue(reply.text.contains("яркая птица"), "ответ модели потерялся: ${reply.text}")
    }

    /** В режиме «С проверкой» тот же вопрос идёт с источниками: это осознанный выбор человека. */
    @Test
    fun entityQuestionIsCheckedInResearchMode() = runBlocking {
        val net = Net()
        val env = env(net)
        env.settings = AssistantSettings(useAI = true, webMode = WebMode.RESEARCH)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Зимородок — небольшая яркая птица."
        }.also { env.ai = it }
        env.engine.handle("кто такой зимородок")
        assertTrue(net.hits.get() > 0, "режим с проверкой не сходил в интернет")
        assertTrue(ai.requests.any { it.system.contains("Факты из интернета") }, "материалы до модели не дошли")
    }

    /** Свежие данные по памяти не отвечают: версии, курсы, цены и расписания ищутся сразу. */
    @Test
    fun freshDataQuestionsAreSearched() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Последняя версия — из материалов."
        }.also { env.ai = it }
        env.engine.handle("какая последняя версия Windows")
        assertTrue(net.hits.get() > 0, "вопрос о свежей версии остался без поиска")
        assertTrue(ai.requests.any { it.system.contains("Факты из интернета") }, "материалы до модели не дошли")
    }

    /** Человек прямо попросил найти в интернете — не ждём решения модели, приносим материалы сразу. */
    @Test
    fun explicitRequestSearchesRightAway() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Windows одиннадцать — последняя версия."
        }.also { env.ai = it }
        env.engine.handle("поищи в интернете, какая последняя версия Windows")
        assertTrue(net.hits.get() > 0, "просьбу найти в интернете проигнорировали")
        assertTrue(ai.requests.any { it.system.contains("Факты из интернета") }, "материалы до модели не дошли")
    }

    /**
     * «Что ты сейчас делаешь?» — разговор, а не запрос свежих данных: слово «сейчас» само по себе
     * не повод идти в интернет. Иначе каждая болтовня стоила бы человеку лишних секунд.
     */
    @Test
    fun chatWithNowWordStaysOffline() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Слушаю тебя и жду вопроса."
        }.also { env.ai = it }
        env.engine.handle("что ты сейчас делаешь")
        assertEquals(0, net.hits.get(), "разговорный вопрос ушёл в интернет")
    }

    /** Даты модель путает, поэтому вопрос «когда» проверяется по источникам, а не по памяти. */
    @Test
    fun dateQuestionIsChecked() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Windows 11 вышла 5 октября 2021 года."
        }.also { env.ai = it }
        env.engine.handle("когда вышла Windows 11")
        assertTrue(net.hits.get() > 0, "дата осталась без проверки")
    }

    /** А «последняя» в вопросе о факте — повод проверить, даже если шаблон поиска не совпал. */
    @Test
    fun latestVersionOfDeviceIsSearched() = runBlocking {
        val net = Net()
        val env = env(net)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Актуальная версия — из материалов."
        }.also { env.ai = it }
        env.engine.handle("какая самая свежая версия Android")
        assertTrue(net.hits.get() > 0, "вопрос о свежей версии остался без поиска")
    }

    /** Режим «без интернета»: поиск выключен, даже если модель просит. */
    @Test
    fun offlineModeNeverSearches() = runBlocking {
        val net = Net()
        val env = env(net)
        env.settings = AssistantSettings(useAI = true, webMode = WebMode.OFF)
        env.ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Без интернета я это не проверю."
        }
        val reply = env.engine.handle("какая последняя версия Windows")
        assertEquals(0, net.hits.get(), "в режиме без интернета всё равно искали")
        assertTrue(!reply.text.contains("Источники"), "в режиме без интернета появились источники: ${reply.text}")
    }

    /** Режим «с проверкой»: проверяем каждый вопрос о мире, материалы приходят сразу. */
    @Test
    fun researchModeChecksEverything() = runBlocking {
        val net = Net()
        val env = env(net)
        env.settings = AssistantSettings(useAI = true, webMode = WebMode.RESEARCH)
        val ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "Чёрная дыра — область с сильной гравитацией."
        }.also { env.ai = it }
        env.engine.handle("что такое чёрная дыра")
        assertTrue(net.hits.get() > 0, "в режиме проверки поиск не запустился")
        val chat = ai.requests.firstOrNull { !it.system.contains("JSON") }
        assertTrue(chat != null, "до собеседника дело не дошло: ${ai.requests.size} запросов")
        assertTrue(chat!!.system.contains("Факты из интернета"), "первый же ответ был без материалов")
    }

    /**
     * Перечень ищется всегда: по памяти модель называет первое, что вспомнит, и путает эпохи
     * («легионы» у неё то римские, то китайские). Названия должны приходить со страниц.
     */
    @Test
    fun listQuestionIsResearched() = runBlocking {
        val net = Net()
        val env = env(net)
        env.ai = ScriptedAI { req ->
            if (req.system.contains("JSON")) "Не поняла команду." else "• Воблеры\n• Блесны"
        }
        env.engine.handle("на что лучше ловить щуку")
        assertTrue(net.hits.get() > 0, "перечень остался без поиска")
    }
}
