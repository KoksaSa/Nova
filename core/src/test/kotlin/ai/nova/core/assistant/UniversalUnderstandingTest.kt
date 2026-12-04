package ai.nova.core.assistant

import ai.nova.core.ScriptedAI
import ai.nova.core.TestEnv
import ai.nova.core.ai.ChatMessage
import ai.nova.core.ai.LocalChat
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Понимает модель, а не список ключевых слов: фраза, которой нет ни в одном правиле,
 * всё равно доходит до модели и получает содержательный ответ — без «не поняла запрос»
 * и без превращения вопроса в заметку.
 */
class UniversalUnderstandingTest {

    /** Модель на телефоне: запоминает, что у неё спросили, и отвечает своим ответом. */
    private class Phone(private val answer: (String) -> String) : LocalChat {
        val asked = mutableListOf<String>()
        val histories = mutableListOf<List<ChatMessage>>()
        override val available = true

        override suspend fun reply(
            system: String,
            history: List<ChatMessage>,
            maxTokens: Int,
            onChunk: ((String) -> Unit)?,
        ): String? {
            val question = history.lastOrNull()?.content.orEmpty()
            asked += question
            histories += history
            return answer(question)
        }

        override suspend fun plan(system: String, phrase: String): String? = null
    }

    private fun env(phone: LocalChat) = TestEnv(localChat = phone).apply { settings = AssistantSettings(useAI = false) }

    /** Вопросы, которых нет ни в правилах, ни в примерах команд приложения. */
    private val UNSEEN = listOf(
        "Назови все легионы, лояльные Императору",
        "Кто такой Хорус",
        "Сколько весит облако",
        "Объясни, почему трава зелёная",
        "Сравни Москву и Петербург по климату",
        "Придумай план на три дня в Казани",
        "Расскажи про восстание Спартака",
        "Перечисли моря Тихого океана",
        "Почему самолёты летают",
        "Чем отличается роман от повести",
    )

    @Test fun unseenQuestionsGetAnswers() = runBlocking {
        val phone = Phone { "Отвечаю: $it" }
        val e = env(phone)
        UNSEEN.forEach { question ->
            val reply = e.engine.handle(question)
            assertTrue(reply.text.isNotBlank(), question)
            assertFalse(reply.text.contains("не поняла", ignoreCase = true), "$question → ${reply.text}")
            assertFalse(reply.text.contains("не понимаю", ignoreCase = true), "$question → ${reply.text}")
            assertFalse(reply.text.contains("Сохранить это как заметку"), "$question → ${reply.text}")
            assertTrue(e.store.notes.all().isEmpty(), "вопрос не превращается в заметку: $question")
        }
        assertTrue(phone.asked.contains("Назови все легионы, лояльные Императору"), "фраза дошла до модели: ${phone.asked}")
        assertTrue(phone.asked.contains("Сколько весит облако"), "фраза дошла до модели: ${phone.asked}")
    }

    /** «А почему он предал?» понимается по истории разговора, а не как новая команда. */
    @Test fun followUpKeepsTheDialog() = runBlocking {
        val phone = Phone { "ответ" }
        val e = env(phone)
        e.engine.handle("Кто такой Хорус")
        e.engine.handle("А почему он предал Императора")
        val history = phone.histories.last()
        assertTrue(history.size >= 3, "история: ${history.map { it.content }}")
        assertTrue(history.dropLast(1).any { it.content.contains("Хорус") }, "история: ${history.map { it.content }}")
    }

    /** Модель сказала «не поняла» — это не ответ: спрашиваем её же как собеседника. */
    @Test fun refusalIsReplacedByARealAnswer() = runBlocking {
        val phone = Phone { "Не поняла вопрос." }
        val cloud = ScriptedAI { request ->
            if (request.system.contains("JSON")) """{"reply":"","actions":[]}""" else "Их девять: Ультрамарины, Кровавые Ангелы и другие."
        }
        val e = TestEnv(localChat = phone).apply {
            settings = AssistantSettings(useAI = true)
            ai = cloud
        }
        val reply = e.engine.handle("Назови все легионы, лояльные Императору")
        assertFalse(reply.text.contains("не поняла", ignoreCase = true), reply.text)
        assertTrue(reply.text.contains("Ультрамарин"), reply.text)
        assertEquals(2, cloud.requests.size, "сначала план, потом разговор: ${cloud.requests.size}")
    }

    /** Точная команда остаётся за правилами: модель её не переписывает. */
    @Test fun commandsStillWinOverChat() = runBlocking {
        val phone = Phone { "просто ответ" }
        val e = env(phone)
        val reply = e.engine.handle("напомни завтра в 10 утра позвонить маме")
        assertEquals(1, e.store.reminders.active().size, reply.text)
        assertTrue(phone.asked.isEmpty(), "команду разбирают правила, модель не нужна")
    }

    /** Модель есть, но не запустилась — показываем причину, а не «не поняла». */
    @Test fun modelProblemIsExplained() = runBlocking {
        val broken = object : LocalChat {
            override val available = true
            override val problem = "мало свободной памяти под модель Qwen3 4B"
            override suspend fun reply(
                system: String,
                history: List<ChatMessage>,
                maxTokens: Int,
                onChunk: ((String) -> Unit)?,
            ): String? = null
        }
        val e = TestEnv(localChat = broken).apply { settings = AssistantSettings(useAI = false) }
        val reply = e.engine.handle("Сколько весит облако")
        assertTrue(reply.text.contains("мало свободной памяти"), reply.text)
        assertFalse(reply.text.contains("не поняла", ignoreCase = true), reply.text)
    }

    /** Системный промпт прямо запрещает отказываться и требует помнить разговор. */
    @Test fun promptForbidsRefusals() {
        val prompt = LocalChat.systemPrompt("Нова", null)
        assertTrue(prompt.contains("Не отвечай «не поняла»"), prompt)
        assertTrue(prompt.contains("Помни предыдущие реплики"), prompt)
    }
}
