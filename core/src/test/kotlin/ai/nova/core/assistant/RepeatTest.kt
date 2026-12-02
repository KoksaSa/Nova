package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * «Повтори» и «повтори про игры»: голосом просят перечитать, а не пересказать диалог.
 */
class RepeatTest {

    @Test fun repeatUnderstandsWhyPeopleAsk() = runTest {
        val env = TestEnv()
        val text = "Сказка про колобка: от бабушки ушёл, от дедушки ушёл."
        env.engine.recordScheduledReport(text)
        // «Повтори, я не услышал» — самый частый вариант: раньше такие фразы уходили модели,
        // и Нова вместо сказки начинала рассказывать, о чём шла речь.
        assertEquals(text, env.engine.handle("повтори, я не услышал").text)
        assertEquals(text, env.engine.handle("Повтори еще раз").text)
        assertEquals(text, env.engine.handle("я не расслышала").text)
        assertEquals(text, env.engine.handle("не понял, повтори").text)
        assertEquals(text, env.engine.handle("скажи ещё раз").text)
    }

    @Test fun repeatAboutTopicReadsTheAnswerAboutIt() = runTest {
        val env = TestEnv()
        val convo = "test"
        env.store.conversations.add(convo, MessageRole.USER, "расскажи сказку про колобка")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Жили-были старик со старухой, испекли колобка.")
        env.store.conversations.add(convo, MessageRole.USER, "какие новости за сегодня")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Главная новость дня — открыли новый мост.")

        // Последний ответ — про новости, но просят сказку: читаем именно сказку.
        val story = env.engine.handle("повтори про сказку").text
        assertTrue(story.contains("колобка"), story)
        assertFalse(story.contains("мост"), story)
        // И наоборот — про новости.
        assertTrue(env.engine.handle("расскажи ещё раз про новости").text.contains("мост"))
    }

    @Test fun topicNameFromTheSummaryWorks() = runTest {
        val env = TestEnv()
        val convo = "test"
        env.store.conversations.add(convo, MessageRole.USER, "поиграем в города")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Москва. Ваш город?")
        env.store.conversations.add(convo, MessageRole.USER, "какие новости")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Открыли новый мост.")
        // В сводке тема названа «играли», а в разговоре было «поиграем в города» — понимаем.
        assertTrue(env.engine.handle("повтори про игры").text.contains("Москва"))
    }

    @Test fun repeatAboutUnknownTopicSaysSo() = runTest {
        val env = TestEnv()
        env.store.conversations.add("test", MessageRole.USER, "какие новости за сегодня")
        env.store.conversations.add("test", MessageRole.ASSISTANT, "Главная новость дня — открыли новый мост.")
        val reply = env.engine.handle("повтори про аквариум").text
        assertTrue(reply.contains("аквариум"), reply)
        assertFalse(reply.contains("вы спросили"), reply)
    }

    @Test fun summaryOfTheDayNamesTopics() = runTest {
        val env = TestEnv()
        val convo = "test"
        env.store.conversations.add(convo, MessageRole.USER, "поиграем в города")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Москва. Ваш город?")
        env.store.conversations.add(convo, MessageRole.USER, "расскажи сказку про репку")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Посадил дед репку.")
        env.store.conversations.add(convo, MessageRole.USER, "какие новости")
        env.store.conversations.add(convo, MessageRole.ASSISTANT, "Открыли новый мост.")

        val reply = env.engine.handle("о чём мы говорили сегодня").text
        // Сводка темами, а не пересказом реплик «вы спросили — я ответила».
        assertTrue(reply.contains("играли"), reply)
        assertTrue(reply.contains("сказки"), reply)
        assertTrue(reply.contains("новости"), reply)
        assertFalse(reply.contains("вы спросили"), reply)
        assertFalse(reply.contains("я ответила"), reply)
    }
}
