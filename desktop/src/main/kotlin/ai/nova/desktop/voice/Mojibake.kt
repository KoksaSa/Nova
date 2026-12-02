package ai.nova.desktop.voice

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Починка «кракозябр» из распознавания речи.
 *
 * Vosk отдаёт строки в UTF-8, а JNA на русской Windows раскодирует их в ANSI-кодовой странице (1251):
 * «включи музыку» превращается в «РІРєР»СЋС‡Рё РјСѓР·С‹РєСѓ». Основное лечение — `jna.encoding=UTF-8`
 * (см. `main()` и `jvmArgs`), а это страховка: если системная раскладка всё же вмешалась,
 * текст восстанавливается обратным пересчётом. Настоящий русский текст не портится: его байты
 * в 1251 не являются корректным UTF-8, и проверка ниже это отсекает.
 */
internal object Mojibake {
    private val ANSI: Charset = runCatching { Charset.forName("windows-1251") }.getOrDefault(Charsets.ISO_8859_1)

    fun repair(text: String): String {
        // Похоже на двойную перекодировку только тогда, когда кириллица пришла «парами» Р/С.
        if (text.count { it == 'Р' || it == 'С' } < 2) return text
        val bytes = encodeStrict(text) ?: return text
        val fixed = decodeStrictUtf8(bytes) ?: return text
        return if (fixed.count { it in CYRILLIC } >= 2) fixed else text
    }

    private fun encodeStrict(text: String): ByteArray? = runCatching {
        val buffer = ANSI.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        ByteArray(buffer.remaining()).also { buffer.get(it) }
    }.getOrNull()

    private fun decodeStrictUtf8(bytes: ByteArray): String? = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull()

    private val CYRILLIC = '\u0400'..'\u04FF'
}
