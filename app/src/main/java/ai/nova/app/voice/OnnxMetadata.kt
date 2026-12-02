package ai.nova.app.voice

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Дописывает в `.onnx` метаданные, которые нужны sherpa-onnx (sample_rate, has_espeak…).
 *
 * Модели Piper с HuggingFace приходят «сырыми», а конвертер sherpa-onnx — это Python и библиотека onnx.
 * Здесь то же самое без библиотек: ONNX — это protobuf, а `metadata_props` — повторяющееся поле № 14
 * в ModelProto; повторяющиеся поля можно просто дописать в конец сообщения.
 */
object OnnxMetadata {
    /** Метаданные для модели Piper VITS: как в скрипте sherpa-onnx `vits-piper.py`. */
    fun piper(sampleRate: Int, voice: String, speakers: Int = 1): Map<String, String> = linkedMapOf(
        "model_type" to "vits",
        "comment" to "piper",
        "language" to "Russian",
        "voice" to voice,
        "version" to "1",
        "has_espeak" to "1",
        "has_g2pw" to "0",
        "n_speakers" to speakers.toString(),
        "sample_rate" to sampleRate.toString(),
    )

    fun append(file: File, meta: Map<String, String>) {
        FileOutputStream(file, true).use { out -> out.write(encode(meta)) }
    }

    /** Байты полей `metadata_props` для [meta] — в том виде, как их пишет protobuf. */
    fun encode(meta: Map<String, String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for ((k, v) in meta) {
            val entry = java.io.ByteArrayOutputStream().also { e ->
                e.field(1, k.toByteArray(Charsets.UTF_8))
                e.field(2, v.toByteArray(Charsets.UTF_8))
            }.toByteArray()
            out.field(METADATA_PROPS, entry)
        }
        return out.toByteArray()
    }

    private const val METADATA_PROPS = 14

    private fun OutputStream.field(number: Int, bytes: ByteArray) {
        varint((number shl 3) or 2)
        varint(bytes.size)
        write(bytes)
    }

    private fun OutputStream.varint(value: Int) {
        var v = value
        while (v and 0x7f.inv() != 0) {
            write((v and 0x7f) or 0x80)
            v = v ushr 7
        }
        write(v)
    }
}
