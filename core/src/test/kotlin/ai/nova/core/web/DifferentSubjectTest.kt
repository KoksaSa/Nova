package ai.nova.core.web

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Соседняя статья — не ответ.
 *
 * На «какая последняя версия Windows» поиск приносит «Windows Server»: слово в начале названия
 * то же, предмет другой. Такая страница не должна попадать в материалы, иначе Нова пересказывает
 * определение серверной системы вместо ответа о версии.
 */
class DifferentSubjectTest {

    @Test
    fun соседнийПредметОтсекается() {
        assertTrue(SourceVerifier.differentSubject("Какая последняя версия Windows?", "Windows Server — Википедия"))
        assertTrue(SourceVerifier.differentSubject("что такое Windows", "Windows Phone — Википедия"))
    }

    @Test
    fun таЖеСтраницаОстаётся() {
        assertFalse(SourceVerifier.differentSubject("Какая последняя версия Windows?", "Windows — Википедия"))
        assertFalse(SourceVerifier.differentSubject("Какая последняя версия Windows?", "Windows 11 — Википедия"))
        assertFalse(SourceVerifier.differentSubject("кто такой зимородок", "Обыкновенный зимородок — Википедия"))
        assertFalse(SourceVerifier.differentSubject("какая последняя версия Windows", "Список версий Windows"))
    }
}
