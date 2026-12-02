package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * «Что ты знаешь обо мне» голосом. Старые версии писали факты о покупках служебным JSON —
 * вслух такой ответ читать нельзя, а повторённые факты звучали по нескольку раз.
 */
class MemoryAnswerTest {

    private fun env() = TestEnv().apply { settings = AssistantSettings(useAI = false) }

    private val rawShoeSize = """{"attribute":"shoe_size","value":"46","source":"user_statement","confidence":"1.0"}"""

    @Test fun factsAreReadAsTextNotAsJson() = runTest {
        val e = env()
        e.store.memories.create(rawShoeSize, "покупки")
        e.store.memories.create("""{"attribute":"preferred_brand","value":"Puma"}""", "покупки")
        val text = e.engine.handle("что ты обо мне знаешь").text
        assertTrue(text.contains("Размер обуви: 46"), text)
        assertTrue(text.contains("Любимый бренд: Puma"), text)
        assertFalse(text.contains("attribute"), text)
        assertFalse(text.contains("{"), text)
    }

    @Test fun repeatedFactIsReadOnce() = runTest {
        val e = env()
        e.store.memories.create(rawShoeSize, "покупки")
        e.time.advanceMillis(1_000)
        e.store.memories.create(rawShoeSize, "покупки")
        val text = e.engine.handle("что ты обо мне знаешь").text
        assertEquals(1, Regex("Размер обуви: 46").findAll(text).count(), text)
    }

    /** В промпт модели факты тоже уходят по-русски: иначе она повторяет служебную строку. */
    @Test fun promptCarriesReadableFacts() = runTest {
        val e = env()
        e.store.memories.create(rawShoeSize, "покупки")
        val prompt = PromptBuilder.build(
            "Нова", e.time.now(), e.time.zone(),
            e.store.memories.all(), emptyList(), null, null, false,
        )
        assertTrue(prompt.contains("Размер обуви: 46"), "факт в промпте должен быть по-русски")
        assertFalse(prompt.contains("\"attribute\""), "служебный JSON в промпт не попадает")
    }
}
