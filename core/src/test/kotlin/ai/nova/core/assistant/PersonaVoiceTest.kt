package ai.nova.core.assistant

import ai.nova.core.ScriptedAI
import ai.nova.core.TestEnv
import ai.nova.core.ai.LocalChat
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Характеры различаются не только промптом модели: те же команды, навыки и подтверждения должны
 * звучать по-разному. Иначе человек выбирает «деловую», а слышит тот же голос, что и у «заботливой».
 */
class PersonaVoiceTest {

    private fun env(p: Persona) = TestEnv().apply { settings = AssistantSettings(useAI = false, persona = p) }

    /** Одна и та же фраза в трёх характерах. */
    private suspend fun three(phrase: String): Map<Persona, String> =
        Persona.entries.associateWith { env(it).engine.handle(phrase).text }

    @Test fun sameCommandSoundsThreeWays() = runTest {
        listOf("потратил 500 на продукты", "добавь задачу купить хлеб", "запиши заметку где ключи").forEach { phrase ->
            val texts = three(phrase)
            assertEquals(3, texts.values.toSet().size, "$phrase → $texts")
        }
        // Деловая говорит предметом и без «я записала».
        val expense = three("потратил 500 на продукты")
        assertTrue(expense.getValue(Persona.BUSINESS).startsWith("Расход:"), expense.toString())
        assertFalse(expense.getValue(Persona.BUSINESS).contains("Записала"), expense.toString())
        // Шутливая начинает с обращения и не скупится на «!».
        val playful = expense.getValue(Persona.PLAYFUL)
        assertTrue(playful.contains("!"), playful)
        assertTrue(listOf("Золотце", "Солнце моё", "Так-так", "Оп-ля", "Ага").any { playful.startsWith(it) }, playful)
        // Заботливая остаётся человеческой: результат и никаких канцеляризмов.
        assertTrue(expense.getValue(Persona.CARING).startsWith("Записала"), expense.toString())
    }

    @Test fun businessIsDryAndShort() = runTest {
        val business = env(Persona.BUSINESS)
        listOf("потратил 500 на продукты", "добавь задачу купить хлеб", "запиши заметку где ключи", "включи фонарик")
            .forEach { phrase ->
                val text = business.engine.handle(phrase).text
                assertFalse(text.contains('!'), "$phrase → $text")
                assertFalse(text.contains("…"), "$phrase → $text")
                assertFalse(text.contains("пожалуйста", ignoreCase = true), "$phrase → $text")
            }
        // Непонятная фраза без модели — не список примеров команд, а короткое объяснение, чего не хватает.
        val hint = business.engine.handle("абракадабра фывапролд").text
        assertTrue(hint.contains("Модель не включена"), hint)
        assertTrue(hint.contains("настройк"), hint)
    }

    @Test fun errorsAreInCharacter() = runTest {
        val caring = env(Persona.CARING).engine.handle("абракадабра фывапролд").text
        val business = env(Persona.BUSINESS).engine.handle("абракадабра фывапролд").text
        val playful = env(Persona.PLAYFUL).engine.handle("абракадабра фывапролд").text
        assertTrue(caring.startsWith("Извините"), caring)
        assertTrue(business.startsWith("Модель не включена"), business)
        assertTrue(playful.startsWith("Ой"), playful)
        // Отказ устройства тоже в своём тоне.
        assertEquals("Так не умею.", env(Persona.BUSINESS).engine.handle("включи фонарик").text)
        assertTrue(env(Persona.CARING).engine.handle("включи фонарик").text.startsWith("Извините"))
        assertTrue(env(Persona.PLAYFUL).engine.handle("включи фонарик").text.startsWith("Ой"))
    }

    @Test fun confirmationsKeepTheirMeaning() {
        val flags = PersonaVoice.Flags(changedData = true)
        // «Включила музыку» — это не «Включено: музыку»: предмет остаётся предметом при любом характере.
        assertEquals("Включила музыку.", PersonaVoice.apply("Включила музыку.", Persona.BUSINESS, 1, flags))
        // Деловая начинает с записи о деньгах, а не с «я».
        assertEquals(
            "Расход: 500 ₽ — Продукты",
            PersonaVoice.apply("Записала расход: 500 ₽ — Продукты", Persona.BUSINESS, 1, flags),
        )
        // Шутливая обращается, но обращение не спорит с делом.
        PersonaVoice.apply("Добавила задачу «Купить хлеб».", Persona.PLAYFUL, 2, flags).let {
            assertFalse(it.startsWith("Ну что!"), it)
            assertTrue(it.contains("Добавила") || it.contains("добавила"), it)
        }
    }

    @Test fun caringSympathisesAndBusinessDoesNot() {
        val flags = PersonaVoice.Flags()
        assertTrue(
            PersonaVoice.apply("Ничего не нашла по запросу «аптека».", Persona.CARING, 1, flags)
                .startsWith("К сожалению, ничего не нашла"),
        )
        assertEquals(
            "Ничего не нашла по запросу «аптека».",
            PersonaVoice.apply("К сожалению, ничего не нашла по запросу «аптека».", Persona.BUSINESS, 1, flags),
        )
    }

    @Test fun longAnswersAndQuestionsAreNotWrapped() = runTest {
        // Список и вопрос — не место для «Золотце!»: шутливая не перебивает содержание.
        val playful = env(Persona.PLAYFUL)
        val plan = playful.engine.handle("что у меня на сегодня").text
        assertFalse(plan.startsWith("Золотце"), plan)
        assertFalse(plan.contains("Можно аплодировать"), plan)
        // Уточняющий вопрос не разукрашиваем: человек должен ответить, а не смеяться.
        val ask = env(Persona.PLAYFUL).engine.handle("напомни позвонить маме").text
        assertFalse(ask.startsWith("Золотце"), ask)
    }

    @Test fun menuAndCategoryTailSpeakInCharacter() = runTest {
        val caring = env(Persona.CARING).engine.handle("что ты умеешь").text
        val business = env(Persona.BUSINESS).engine.handle("что ты умеешь").text
        val playful = env(Persona.PLAYFUL).engine.handle("что ты умеешь").text
        assertEquals(3, setOf(caring, business, playful).size)
        assertTrue(caring.endsWith("Расскажу спокойно и по порядку."), caring)
        assertTrue(business.endsWith("«про маршруты»."), business)
        assertTrue(playful.endsWith("О чём поболтаем? Выбирайте!"), playful)
        // Категории одинаковые: характер меняет слова вокруг, а не то, что Нова умеет.
        listOf(caring, business, playful).forEach {
            assertTrue(it.contains("Деньги и счёт"), it)
            assertTrue(it.contains("Маршруты и места рядом"), it)
        }
        val businessEnv = env(Persona.BUSINESS)
        businessEnv.engine.handle("что ты умеешь")
        val tail = businessEnv.engine.handle("про деньги").text
        assertTrue(tail.endsWith("Примеры — в настройках, раздел «Что умеет Нова»."), tail)
    }

    @Test fun modelAnswersAreNotRewrittenTwice() = runTest {
        // Модель уже говорит в своём характере по промпту: механические правила к её ответу не применяются.
        val e = TestEnv().apply { settings = AssistantSettings(useAI = true, persona = Persona.BUSINESS) }
        e.ai = ScriptedAI { """{"reply":"Готово! Всё сделано…","actions":[],"expect_followup":false,"topic":null}""" }
        assertEquals("Готово! Всё сделано…", e.engine.handle("расскажи что-нибудь о море").text)
    }

    @Test fun offlineModelGetsTheCharacterNotOneLine() {
        val prompts = Persona.entries.map { LocalChat.systemPrompt("Нова", "Саня", it.personality.localPrompt) }
        assertEquals(3, prompts.toSet().size)
        prompts.forEach { prompt ->
            assertTrue(prompt.contains("Характер — главнее общих правил"), prompt)
            // У каждого характера есть пример — маленькая модель цепляется за пример, а не за описание.
            assertTrue(prompt.contains("Пример:"), prompt)
        }
        assertTrue(Persona.BUSINESS.personality.localPrompt.contains("одно короткое предложение"))
        assertTrue(Persona.PLAYFUL.personality.localPrompt.contains("Золотце"))
        assertTrue(Persona.CARING.personality.localPrompt.contains("«вы»"))
    }

    @Test fun paceAndSamplesDiffer() {
        assertEquals(3, Persona.entries.map { it.pace }.toSet().size)
        assertTrue(Persona.CARING.pace < Persona.BUSINESS.pace, "заботливая говорит медленнее")
        assertEquals(3, Persona.entries.map { it.sample }.toSet().size)
        // Пример в настройках — это фраза самого характера, а не описание.
        assertTrue(Persona.PLAYFUL.sample.contains("!"), Persona.PLAYFUL.sample)
        assertNotEquals(Persona.CARING.sample, Persona.BUSINESS.sample)
    }

    @Test fun scheduledGreetingIsInCharacter() {
        assertEquals("Доброе утро, Саня!", Persona.CARING.briefGreeting(7, "Саня"))
        assertEquals("Доброе утро, Саня.", Persona.BUSINESS.briefGreeting(7, "Саня"))
        assertEquals("Доброе утро, Саня! Поехали!", Persona.PLAYFUL.briefGreeting(7, "Саня"))
    }
}
