package ai.nova.core.skills

import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Живая проверка источников ответа на настоящем интернете.
 *
 * Запуск: `NOVA_LIVE_RESEARCH=1 ./gradlew :core:test --tests "ai.nova.core.skills.LiveResearchTest"`.
 * Без переменной тест пропускается: в CI и на чужой машине сеть не нужна.
 */
class LiveResearchTest {

    private val questions = listOf(
        "какая игра получила награду игра года в 2026 году",
        "почему небо синее",
        "что такое фотосинтез",
        "кто написал войну и мир",
        "сколько спутников у марса",
    )

    @Test
    fun openSourcesAnswerRealQuestions() = runBlocking {
        if (System.getenv("NOVA_LIVE_RESEARCH") == null) return@runBlocking
        val service = ResearchService(
            HttpClient(Java) {
                expectSuccess = false
                install(HttpTimeout) { requestTimeoutMillis = 20_000; connectTimeoutMillis = 10_000 }
            },
        )
        val silent = ArrayList<String>()
        questions.forEach { q ->
            val dossier = service.gather(q)
            if (dossier.isEmpty) silent += "$q (запрос: ${dossier.query})"
        }
        assertTrue(silent.isEmpty(), "источники ничего не дали: $silent")
    }
}
