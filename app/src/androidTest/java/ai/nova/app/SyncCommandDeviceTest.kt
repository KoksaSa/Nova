package ai.nova.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверка на телефоне: просьба отправить данные на компьютер — это команда синхронизации,
 * а не вопрос модели. Раньше такая фраза получала ответ «модель не загрузилась, мало памяти».
 */
@RunWith(AndroidJUnit4::class)
class SyncCommandDeviceTest {

    private val container: AppContainer
        get() = ApplicationProvider.getApplicationContext<NovaApp>().container

    private fun answer(phrase: String): String = runBlocking {
        val text = container.engine.handle(phrase).text
        println("DEVICE «$phrase» → $text")
        text
    }

    @Test
    fun sendToComputerIsNotAMemoryProblem() {
        listOf("Отправь данные на компьютер", "синхронизируйся", "скинь все записи на комп").forEach { phrase ->
            val text = answer(phrase)
            assertFalse("«$phrase»: $text", text.contains("памят", ignoreCase = true))
            assertFalse("«$phrase»: $text", text.contains("не загрузилась", ignoreCase = true))
            assertTrue(
                "«$phrase»: $text",
                listOf("аккаунт", "интернет", "синхронизирова", "Отправил", "Получила").any { text.contains(it, ignoreCase = true) },
            )
        }
    }

    /** С именем «Джарвис» Нова говорит о себе в мужском роде — и в ответе на команду тоже. */
    @Test
    fun jarvisAnswersInMasculine() = runBlocking {
        val settings = container.settings.current()
        try {
            container.settings.setAssistantName("Джарвис")
            val text = container.engine.handle("синхронизируйся").text
            println("DEVICE «джарвис» → $text")
            val feminine = listOf("Отправила", "Получила", "Синхронизировала", "отправила", "получила")
            feminine.forEach { word ->
                assertFalse("женский род при имени Джарвис: $text", text.contains(word))
            }
        } finally {
            container.settings.setAssistantName(settings.assistantName)
        }
    }
}
