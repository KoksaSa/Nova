package ai.nova.desktop.voice

import ai.nova.core.util.Logger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Line
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine

/** Звуковое устройство в настройках: [id] переживает перезапуск, [label] — то, что видит человек. */
data class AudioDevice(val id: String, val label: String)

/**
 * Микрофоны и колонки компьютера. Пустой id — «как в системе»: тогда Нова берёт устройство по умолчанию
 * и сама переключается на наушники, когда их подключили.
 */
object AudioDevices {
    const val SYSTEM = ""
    const val SYSTEM_LABEL = "Система по умолчанию"

    fun inputs(): List<AudioDevice> = listOf(AudioDevice(SYSTEM, SYSTEM_LABEL)) + enumerate(TargetDataLine::class.java)

    fun outputs(): List<AudioDevice> = listOf(AudioDevice(SYSTEM, SYSTEM_LABEL)) + enumerate(SourceDataLine::class.java)

    /** id выбранного устройства в понятном виде — для журнала. */
    fun describe(id: String): String = if (id.isBlank()) SYSTEM_LABEL else id.substringBefore('|')

    private fun enumerate(cls: Class<*>): List<AudioDevice> = runCatching {
        AudioSystem.getMixerInfo().mapNotNull { info ->
            val mixer = runCatching { AudioSystem.getMixer(info) }.getOrNull() ?: return@mapNotNull null
            if (!hasLines(mixer, cls)) return@mapNotNull null
            AudioDevice(idOf(info), info.name.ifBlank { info.description })
        }.distinctBy { it.id }
    }.onFailure { Logger.w(TAG, "Список устройств звука не прочитался", it) }.getOrDefault(emptyList())

    private fun idOf(info: Mixer.Info) = info.name + "|" + info.description

    /**
     * Формат не проверяем: микрофон может не уметь 16 кГц, но уметь 48 кГц — частоту подберём при открытии.
     */
    private fun hasLines(mixer: Mixer, cls: Class<*>): Boolean = runCatching {
        val infos: Array<Line.Info> = if (cls == TargetDataLine::class.java) mixer.targetLineInfo else mixer.sourceLineInfo
        infos.any { cls.isAssignableFrom(it.lineClass) }
    }.getOrDefault(false)

    private fun mixer(id: String): Mixer? {
        if (id.isBlank()) return null
        val info = AudioSystem.getMixerInfo().firstOrNull { idOf(it) == id }
        if (info == null) {
            Logger.i(TAG, "Выбранное устройство звука не найдено — беру устройство по умолчанию")
            return null
        }
        return runCatching { AudioSystem.getMixer(info) }.getOrNull()
    }

    /**
     * Микрофон выбранного устройства. 16 кГц умеет не каждый: пробуем родные частоты устройства и
     * пересчитываем звук в 16 кГц — Vosk понимает только такой формат.
     */
    internal fun openCapture(id: String, target: AudioFormat): CaptureLine {
        val mixer = mixer(id)
        val wanted = target.sampleRate.toInt()
        var last: Throwable? = null
        for (rate in intArrayOf(wanted) + CAPTURE_RATES) {
            val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
            val line = try {
                if (mixer == null) AudioSystem.getTargetDataLine(format)
                else mixer.getLine(DataLine.Info(TargetDataLine::class.java, format)) as TargetDataLine
            } catch (e: Exception) {
                last = e; continue
            }
            try {
                line.open(format, rate / 5 * 2) // 200 мс
            } catch (e: Exception) {
                last = e; runCatching { line.close() }; continue
            }
            return CaptureLine(line, if (rate == wanted) null else Resampler(rate, wanted))
        }
        throw IllegalStateException("Микрофон недоступен: ${describe(id)}", last)
    }

    /** Колонки выбранного устройства; если оно пропало — устройство по умолчанию, чтобы Нова не замолчала. */
    internal fun openPlayback(id: String, format: AudioFormat): SourceDataLine {
        val mixer = mixer(id)
        var last: Throwable? = null
        if (mixer != null) {
            runCatching { openLine(mixer, format) }.onSuccess { return it }.onFailure {
                last = it
                Logger.w(TAG, "Устройство вывода не открылось — играю через устройство по умолчанию", it)
            }
        }
        runCatching { openLine(null, format) }.onSuccess { return it }.onFailure { last = it }
        throw IllegalStateException("Нет устройства для звука", last)
    }

    private fun openLine(mixer: Mixer?, format: AudioFormat): SourceDataLine {
        val line = if (mixer == null) AudioSystem.getSourceDataLine(format)
        else mixer.getLine(DataLine.Info(SourceDataLine::class.java, format)) as SourceDataLine
        try {
            line.open(format)
        } catch (e: Exception) {
            runCatching { line.close() }
            throw e
        }
        return line
    }

    private const val TAG = "Audio"
    private val CAPTURE_RATES = intArrayOf(48_000, 44_100, 32_000, 22_050, 8_000)
}

/** Открытый микрофон: всегда отдаёт 16 бит моно на частоте [AudioFormat.sampleRate] цели. */
internal class CaptureLine(private val line: TargetDataLine, private val resampler: Resampler?) : AutoCloseable {
    private val raw = ByteArray(16 * 1024)
    private val input = ShortArray(raw.size / 2)
    private val output = ShortArray(raw.size)
    private var carry = ByteArray(0)

    fun start() = line.start()

    fun stop() { runCatching { line.stop() } }

    /** Сколько байт 16 кГц моно прочитано в [dst]; 0 — данных пока нет. */
    fun read(dst: ByteArray, off: Int, len: Int): Int {
        val rs = resampler ?: return line.read(dst, off, len)
        var written = 0
        if (carry.isNotEmpty()) {
            written = minOf(carry.size, len)
            System.arraycopy(carry, 0, dst, off, written)
            carry = if (written == carry.size) ByteArray(0) else carry.copyOfRange(written, carry.size)
        }
        var guard = 0
        while (written < len && guard++ < 8) {
            val got = line.read(raw, 0, raw.size)
            if (got <= 0) break
            val frames = got / 2
            var i = 0
            while (i < frames) {
                input[i] = ((raw[2 * i].toInt() and 0xff) or (raw[2 * i + 1].toInt() shl 8)).toShort()
                i++
            }
            val produced = rs.process(input, frames, output)
            var b = 0
            while (b < produced) {
                val value = output[b].toInt()
                if (written + 2 <= len) {
                    dst[off + written] = (value and 0xff).toByte()
                    dst[off + written + 1] = (value shr 8).toByte()
                    written += 2
                } else {
                    carry += byteArrayOf((value and 0xff).toByte(), (value shr 8).toByte())
                }
                b++
            }
        }
        return written
    }

    override fun close() { runCatching { line.stop(); line.close() } }
}

/** Линейное пересчитывание частоты: 48 кГц с микрофона → 16 кГц для распознавания. */
internal class Resampler(from: Int, to: Int) {
    private val step = from.toDouble() / to
    private var buffer = ShortArray(0)
    private var pos = 0.0

    /** Читает [count] сэмплов из [input] и пишет в [out] столько, сколько получилось. */
    fun process(input: ShortArray, count: Int, out: ShortArray): Int {
        val start = pos.toInt().coerceIn(0, buffer.size)
        val keep = buffer.size - start
        val merged = ShortArray(keep + count)
        System.arraycopy(buffer, start, merged, 0, keep)
        System.arraycopy(input, 0, merged, keep, count)
        var p = pos - start
        var written = 0
        while (p.toInt() + 1 < merged.size && written < out.size) {
            val i = p.toInt()
            val f = p - i
            val a = merged[i].toDouble()
            out[written++] = (a + (merged[i + 1] - a) * f).toInt().toShort()
            p += step
        }
        val next = p.toInt().coerceIn(0, merged.size)
        buffer = merged.copyOfRange(next, merged.size)
        pos = p - next
        return written
    }
}

/** Проигрывание готового PCM (16 бит моно) через выбранное устройство; [stop] обрывает звук. */
internal class PcmOutput(private val device: () -> String) {
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var stopped = false

    fun play(samples: ShortArray, rate: Int): Boolean {
        if (samples.isEmpty()) return true
        stopped = false
        val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
        val out = runCatching { AudioDevices.openPlayback(device(), format) }
            .onFailure { Logger.w("Audio", "Звук не проиграл", it) }
            .getOrNull() ?: return false
        line = out
        try {
            out.start()
            val bytes = ByteArray(samples.size * 2)
            samples.forEachIndexed { i, v ->
                val value = v.toInt()
                bytes[2 * i] = (value and 0xff).toByte()
                bytes[2 * i + 1] = (value shr 8).toByte()
            }
            var off = 0
            while (off < bytes.size && !stopped) {
                val n = out.write(bytes, off, minOf(4096, bytes.size - off))
                if (n <= 0) break
                off += n
            }
            if (!stopped) out.drain()
            return true
        } finally {
            runCatching { out.stop(); out.close() }
            line = null
        }
    }

    fun stop() {
        stopped = true
        line?.let { runCatching { it.stop(); it.flush() } }
    }
}
