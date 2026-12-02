package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 3.9.0: короткие подтверждения и никаких повторов уже прозвучавшего — ответы читаются вслух. */
class VoiceReplyTest {
    private suspend fun env() = TestEnv().apply { settings = AssistantSettings(useAI = false) }

    @Test fun shoppingOnlyDoesNotRepeatIngredients() = runTest {
        val e = env()
        val card = e.engine.handle("как приготовить плов")
        assertTrue(card.text.contains("Вам понадобится"), card.text)

        val shop = e.engine.handle("добавь в покупки")
        assertTrue(shop.text.contains("Добавила в покупки"), shop.text)
        assertFalse(shop.text.contains("понадобится"), "ингредиенты уже звучали: ${shop.text}")
        assertFalse(shop.text.contains("рис"), "ингредиенты уже звучали: ${shop.text}")
        assertFalse(shop.text.contains("Ингредиенты"), shop.text)
        // Подсказка на следующий шаг остаётся.
        assertTrue(shop.text.contains("помоги приготовить"), shop.text)
    }

    @Test fun fewItemsAreNamed() = runTest {
        val e = env()
        val r = e.engine.handle("добавь в покупки молоко и хлеб")
        assertTrue(r.text.contains("Добавила в покупки: молоко, хлеб."), r.text)
    }

    @Test fun longListIsCountedNotRead() = runTest {
        val e = env()
        val r = e.engine.handle("добавь в покупки молоко, хлеб, яйца, сыр, масло")
        assertTrue(r.text.contains("Добавила в покупки — 5 пунктов."), r.text)
        assertFalse(r.text.contains("молоко"), "список вслух не читаем: ${r.text}")
        assertEquals(5, e.store.shopping.all().size)
    }
}
