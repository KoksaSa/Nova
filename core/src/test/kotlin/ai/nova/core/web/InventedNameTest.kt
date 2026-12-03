package ai.nova.core.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Названия, которых нет в источниках, — выдумка.
 *
 * Модель любит «вспомнить» книгу или приманку, которой не существует, и вставить её в перечень.
 * Такой пункт выбрасывается целиком, а не остаётся абзацем с честной оговоркой.
 */
class InventedNameTest {

    private fun fact(text: String, source: Int = 1) =
        WebFact(source = source, text = text, site = "example.org", url = "https://example.org/$source")

    private val fishing = listOf(
        fact(
            "Для щуки применяют блесны, воблеры, джеркбейты, крупный джиг и живца: щука хватает " +
                "приманку у дна и у кромки камыша.",
        ),
        fact(
            "Крупная щука берёт крупный воблер и джеркбейт, а по открытой воде работает колеблющаяся блесна.",
            source = 2,
        ),
    )

    @Test
    fun выдуманноеНазваниеОтбрасывается() {
        val draft = "Для щуки применяют блесны и воблеры.\n\nЛучшая приманка — «Ночной Пожиратель» от Мегалур."
        val result = ClaimValidator.validate(draft, fishing)
        assertTrue(
            result.claims.any { it.status == ClaimStatus.CONTRADICTED },
            "выдуманная приманка осталась подтверждённой: ${result.claims.map { it.status }}",
        )
        assertTrue(
            result.text.none { it.isDigit() } && !result.text.contains("Пожиратель"),
            "выдуманная приманка попала в ответ: ${result.text}",
        )
    }

    @Test
    fun настоящееНазваниеIзИсточникаОстаётся() {
        val draft = "По открытой воде работает блесна, а крупную щуку ловят на джеркбейт."
        val result = ClaimValidator.validate(draft, fishing)
        assertEquals(0, result.dropped, "правдивый пункт выброшен: ${result.claims.map { it.status }}")
        assertTrue(result.text.contains("джеркбейт"), "ответ потерял суть: ${result.text}")
    }
}
