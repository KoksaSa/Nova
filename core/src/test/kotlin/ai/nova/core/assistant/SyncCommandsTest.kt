package ai.nova.core.assistant

import ai.nova.core.sync.SyncReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * «Отправь данные на компьютер» — команда обмена с устройствами, а не вопрос модели.
 * Раньше такая фраза уходила офлайн-модели и получала «мало памяти».
 */
class SyncCommandsTest {

    @Test fun recognizesSendEverythingToComputer() {
        listOf(
            "Отправь данные на компьютер",
            "отправь всё на комп",
            "скинь все данные на компьютер",
            "отправь все на компьютер",
            "передай данные на пк",
            "синхронизируйся",
            "синхронизация",
            "синхронизируй все",
            "Синхронизируйся!",
            "обменяйся данными",
        ).forEach { phrase ->
            assertEquals(SyncCommands.Scope.ALL, SyncCommands.parse(phrase), "не поняла «$phrase»")
        }
    }

    @Test fun knowsWhatExactlyToSend() {
        assertEquals(SyncCommands.Scope.NOTES, SyncCommands.parse("Отправь мои записи на компьютер"))
        assertEquals(SyncCommands.Scope.NOTES, SyncCommands.parse("отправь заметки на комп"))
        assertEquals(SyncCommands.Scope.TASKS, SyncCommands.parse("отправь задачи на компьютер"))
        assertEquals(SyncCommands.Scope.EXPENSES, SyncCommands.parse("скинь расходы на пк"))
    }

    @Test fun doesNotTakeOtherRequests() {
        listOf(
            "отправь сообщение маме",
            "открой компьютер",
            "что такое синхронизация",
            "сколько памяти на телефоне",
            "отправь письмо на почту",
        ).forEach { phrase -> assertNull(SyncCommands.parse(phrase), "лишняя команда: «$phrase»") }
    }

    @Test fun answerTellsWhatHappened() {
        assertTrue(
            SyncCommands.answer(SyncCommands.Result.Done(SyncReport(pushed = 3, pulled = 1)))
                .startsWith("Отправила на компьютер: 3 записи. С компьютера пришло: 1 запись."),
        )
        // На самом компьютере «на компьютер» звучит странно: данные уходят на остальные устройства.
        assertTrue(
            SyncCommands.answer(
                SyncCommands.Result.Done(SyncReport(pushed = 3, pulled = 1)),
                target = SyncCommands.Target.DEVICES,
            ).startsWith("Отправила на устройства: 3 записи. С устройств пришло: 1 запись."),
        )
        assertTrue(
            SyncCommands.answer(SyncCommands.Result.Done(SyncReport()))
                .startsWith("Всё уже синхронизировано"),
        )
        assertTrue(
            SyncCommands.answer(SyncCommands.Result.Done(SyncReport(offline = true)))
                .startsWith("Связи с сервером нет"),
        )
        assertTrue(SyncCommands.answer(SyncCommands.Result.NoAccount).contains("войдите в аккаунт"))
    }

    /** Мужское имя — мужской род в ответе: «Отправила» → «Отправил». */
    @Test fun maleAssistantSpeaksInMasculine() {
        val text = SyncCommands.answer(SyncCommands.Result.Done(SyncReport(pushed = 2, pulled = 0)))
        val male = ai.nova.core.nlp.RuGender.masculine(text)
        assertTrue(male.startsWith("Отправил на компьютер: 2 записи"), male)
        // «Получила с компьютера» — тоже про Нову, а не про записи.
        val pulled = ai.nova.core.nlp.RuGender.masculine(
            SyncCommands.answer(SyncCommands.Result.Done(SyncReport(pushed = 0, pulled = 3))),
        )
        assertTrue(pulled.startsWith("Получил с компьютера: 3 записи"), pulled)
        // И когда речь о записях, а не обо всём подряд.
        val notes = ai.nova.core.nlp.RuGender.masculine(
            SyncCommands.answer(SyncCommands.Result.Done(SyncReport(pushed = 1, pulled = 0)), SyncCommands.Scope.NOTES),
        )
        assertTrue(notes.startsWith("Отправил записи на компьютер: 1 запись"), notes)
    }
}

/** Команда синхронизации в движке: отвечает сама, не спрашивая модель. */
class SyncCommandEngineTest {
    @Test fun syncCommandAnswersWithoutModel() = kotlinx.coroutines.test.runTest {
        val env = ai.nova.core.TestEnv()
        env.syncResult = ai.nova.core.assistant.SyncCommands.Result.Done(ai.nova.core.sync.SyncReport(pushed = 4, pulled = 0))
        val reply = env.engine.handle("Отправь данные на компьютер")
        assertEquals(1, env.syncs)
        assertTrue(reply.text.startsWith("Отправила на компьютер: 4 записи"), reply.text)
    }

    @Test fun withoutAccountSaysHowToEnable() = kotlinx.coroutines.test.runTest {
        val env = ai.nova.core.TestEnv()
        val reply = env.engine.handle("синхронизируйся")
        assertTrue(reply.text.contains("войдите в аккаунт"), reply.text)
    }

    /** Мужское имя ассистента — мужской род и в ответе про синхронизацию. */
    @Test fun jarvisSpeaksInMasculine() = kotlinx.coroutines.test.runTest {
        val env = ai.nova.core.TestEnv()
        env.settings = env.settings.copy(assistantName = "Джарвис")
        env.syncResult = ai.nova.core.assistant.SyncCommands.Result.Done(ai.nova.core.sync.SyncReport(pushed = 2, pulled = 0))
        val reply = env.engine.handle("отправь все на компьютер")
        assertTrue(reply.text.startsWith("Отправил на компьютер"), reply.text)
    }
}
