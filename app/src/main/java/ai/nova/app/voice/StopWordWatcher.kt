package ai.nova.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import ai.nova.core.data.NovaJson
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.Recognizer

/** Слова, которые всегда останавливают Нова — и в разговоре, и пока она говорит. */
object StopWords {
    private val PHRASES = setOf(
        "стоп", "стой", "хватит", "замолчи", "замолчи пожалуйста", "тихо", "остановись", "прекрати", "перестань", "молчи",
        "стоп стоп", "всё стоп", "все стоп", "нова стоп", "стоп нова", "хватит говорить",
    )

    /** Вся фраза — команда остановки (имя ассистента и «пожалуйста» не мешают). */
    fun isStop(text: String, name: String = "нова"): Boolean {
        val words = words(text, name)
        if (words.isEmpty()) return false
        return words.joinToString(" ") in PHRASES || words.all { it in SINGLE }
    }

    /**
     * Фраза заканчивается командой остановки: «…сегодня у вас стоп». Нужно, когда микрофон без эхоподавления
     * слышит и ответ самой Нова — распознаватель копит её слова, и целиком фраза никогда не равна «стоп».
     */
    fun endsWithStop(text: String, name: String = "нова"): Boolean {
        val words = words(text, name)
        if (words.isEmpty()) return false
        return words.takeLast(2).joinToString(" ") in PHRASES || words.last() in SINGLE
    }

    private fun words(text: String, name: String): List<String> {
        val skip = setOf(RuTokenizer.normalize(name).trim(), "пожалуйста", "нова")
        return RuTokenizer.normalize(text).split(' ', ',', '.', '!', '?').map { it.trim() }.filter { it.isNotEmpty() && it !in skip }
    }

    private val SINGLE = setOf("стоп", "стой", "хватит", "замолчи", "тихо", "молчи", "прекрати", "перестань", "остановись")

    /**
     * Словарь для распознавателя: слова остановки, имя ассистента и «[unk]» на всё остальное.
     * Имя в словаре — чтобы «Нова» тоже перебивала: человек зовёт её по имени, когда она заговорила не то.
     */
    fun grammar(name: String = "нова"): String {
        val words = (SINGLE + PHRASES.flatMap { it.split(' ') } + nameWords(name)).filter { it.isNotBlank() }.distinct()
        return (words + "[unk]").joinToString(",", "[", "]") { "\"$it\"" }
    }

    /**
     * Обращение по имени: «нова», «нова, выключи музыку», «слушай нова». Так человека зовут, когда он хочет
     * перебить. Имя в начале фразы — всегда обращение; внутри — только если кроме него почти ничего нет
     * («я нова и готова помочь» — это собственная речь, её не считаем).
     */
    fun isName(text: String, name: String = "нова"): Boolean {
        val tokens = RuTokenizer.normalize(text).split(' ', ',', '.', '!', '?').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val nameWords = nameWords(name)
        val at = tokens.indexOfFirst { it in nameWords }
        if (at < 0) return false
        if (at == 0) return true
        return at <= 1 && tokens.count { it !in nameWords && it != "пожалуйста" } <= 2
    }

    /**
     * Имя прозвучало в конце фразы: «…нова». Нужно для потока распознавания, где к имени прилипает
     * всё, что микрофон услышал раньше (эхо собственной речи Нова приходит как «[unk]»).
     */
    fun endsWithName(text: String, name: String = "нова"): Boolean {
        val tokens = RuTokenizer.normalize(text).split(' ', ',', '.', '!', '?').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val nameWords = nameWords(name)
        return tokens.takeLast(2).any { it in nameWords }
    }

    /** Как имя ассистента приходит из распознавания: только само слово, без «пожалуйста» и лишних фраз. */
    private fun nameWords(name: String): List<String> =
        listOf(RuTokenizer.normalize(name).trim().ifBlank { "нова" }).filter { it.isNotBlank() && ' ' !in it }

}

/** Чем закончилось слушание во время речи Нова. */
enum class Interruption {
    NONE,
    /** Сказали «стоп»/«хватит» — разговор заканчивается. */
    STOP_WORD,
    /** Просто начали говорить — озвучку останавливаем, но разговор продолжаем. */
    SPEECH,
}

/**
 * Слушает «стоп», пока Нова говорит. Отдельная маленькая грамматика Vosk знает только слова остановки,
 * а запись идёт с эхоподавлением — собственный голос Нова почти не мешает. Всё на устройстве.
 *
 * Кроме слова «стоп» ловится и просто начало речи ([Interruption.SPEECH]): человек привык перебивать
 * собеседника, а не ждать конца фразы. Порог громкости выше шумового фона в несколько раз и держится
 * не меньше [SPEECH_FRAMES] кадров подряд — щелчок или эхо собственного голоса не считаются.
 */
class StopWordWatcher(private val context: Context, private val engine: VoskEngine, private val models: VoskModelManager) {

    /** Пользователь сказал «стоп» — разговор заканчивается. Обёртка над [awaitInterruption]. */
    @SuppressLint("MissingPermission")
    suspend fun awaitStop(name: String = "нова"): Boolean = awaitInterruption(name = name) == Interruption.STOP_WORD

    /**
     * Слушает, пока Нова говорит: «стоп» останавливает разговор, [bargeIn] — любая речь останавливает озвучку.
     * [Interruption.NONE] — слушать нельзя (нет модели, микрофона или разрешения). Отменяется снаружи.
     */
    @SuppressLint("MissingPermission")
    suspend fun awaitInterruption(bargeIn: Boolean = false, name: String = "нова"): Interruption = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return@withContext Interruption.NONE
        // Встроенная модель распаковывается при первом ответе — со следующего ответа «стоп» работает и во время речи.
        if (!models.ensureReady()) return@withContext Interruption.NONE
        val model = engine.model() ?: return@withContext Interruption.NONE
        val rate = VoskSpeechProvider.SAMPLE_RATE.toInt()
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return@withContext Interruption.NONE
        var recognizer: Recognizer? = null
        var record: AudioRecord? = null
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            recognizer = Recognizer(model, rate.toFloat(), StopWords.grammar(name)).apply { setWords(true) }
            // VOICE_COMMUNICATION включает системное эхоподавление: динамик (ответ Нова) вычитается из микрофона.
            // Если этот источник на телефоне не открылся — работаем с обычным микрофоном: «стоп» важнее качества.
            record = openRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, minBuf)
                ?: openRecord(MediaRecorder.AudioSource.MIC, rate, minBuf)
                ?: return@withContext Interruption.NONE
            if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
            if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
            record.startRecording()
            val buffer = ShortArray(minBuf / 2)
            var floor = 0.0
            var loudFrames = 0
            var lastVoiceAt = 0L
            val startedAt = android.os.SystemClock.elapsedRealtime()
            var warmedUp = false
            var lastDiagAt = 0L
            while (isActive) {
                val n = record.read(buffer, 0, buffer.size)
                // Ошибка чтения (микрофон занят или отобран) — выходим; пустое чтение не должно грузить процессор.
                if (n < 0) return@withContext Interruption.NONE
                if (n == 0) { kotlinx.coroutines.delay(20); continue }
                val level = rms(buffer, n)
                // Шумовой фон обновляем только на тихих кадрах, иначе собственный голос поднимет порог.
                if (level < floor * 1.5 || floor == 0.0) floor = floor * 0.9 + level * 0.1
                val threshold = maxOf(MIN_RMS, floor * 3.0)
                val now = android.os.SystemClock.elapsedRealtime()
                // Диагностика для разбора «не перебивается»: тихо ли в микрофоне и что слышит распознаватель.
                if (now - lastDiagAt >= DIAG_MS) {
                    lastDiagAt = now
                    val heard = runCatching { partialText(recognizer.partialResult) }.getOrDefault("")
                    Logger.d(TAG, "уровень ${level.toInt()} порог ${threshold.toInt()} голос ${now - lastVoiceAt <= VOICE_AFTER_MS}" +
                        if (heard.isBlank()) "" else " слышу: $heard")
                }
                loudFrames = if (level > threshold) loudFrames + 1 else 0
                if (loudFrames >= VOICE_FRAMES) lastVoiceAt = now
                // Первые мгновения новой фразы — атака собственного голоса и «разогрев» эхоподавления:
                // в это время команды не слушаем, иначе Нова обрывает сама себя на первом слове.
                if (!warmedUp) {
                    warmedUp = now - startedAt >= GRACE_MS
                    runCatching { recognizer.acceptWaveForm(buffer, n) }
                    continue
                }
                if (bargeIn && loudFrames >= SPEECH_FRAMES) return@withContext Interruption.SPEECH
                // Слова остановки принимаем только рядом с живым голосом в микрофоне: распознаватель
                // с жёсткой грамматикой «слышит» слова остановки и в остатках эха собственной речи Нова.
                val voiceHeard = now - lastVoiceAt <= VOICE_AFTER_MS
                if (recognizer.acceptWaveForm(buffer, n)) {
                    // Итог фразы: слово остановки — с проверкой уверенности, имя — по словам результата.
                    val said = textOf(recognizer.result)
                    if (voiceHeard && said.isNotEmpty()) {
                        if (heardStop(recognizer.result) || StopWords.endsWithStop(said, name)) return@withContext Interruption.STOP_WORD
                        if (StopWords.endsWithName(said, name) || StopWords.isName(said, name)) return@withContext Interruption.SPEECH
                    }
                } else {
                    // Ждать конца фразы не нужно: слово распознаётся уже на лету.
                    // Смотрим на конец фразы: распознаватель копит всё, что слышал, и «стоп» приходит
                    // не одним словом, а хвостом («[unk] стоп») — целиком такая фраза командой не считается.
                    val heard = partialText(recognizer.partialResult)
                    if (voiceHeard && heard.isNotEmpty()) {
                        if (StopWords.endsWithStop(heard, name)) return@withContext Interruption.STOP_WORD
                        // Позвали по имени — замолкаем и слушаем, что человек хотел сказать.
                        if (StopWords.endsWithName(heard, name)) return@withContext Interruption.SPEECH
                    }
                }
            }
            Interruption.NONE
        } catch (e: Exception) {
            Logger.w(TAG, "Не удалось слушать «стоп»", e)
            Interruption.NONE
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { aec?.release() }
            runCatching { ns?.release() }
            runCatching { recognizer?.close() }
        }
    }

    /** Открыть микрофон выбранным источником; null — телефон этот источник не отдал. */
    @SuppressLint("MissingPermission")
    private fun openRecord(source: Int, rate: Int, minBuf: Int): AudioRecord? {
        val record = runCatching {
            AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
        }.getOrNull() ?: return null
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return null
        }
        return record
    }

    /** Итог распознавателя ({"text":"стоп"}). */
    private fun textOf(json: String): String =
        runCatching { NovaJson.parseToJsonElement(json).jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            .getOrDefault("")

    /** Текст промежуточного результата Vosk ({"partial":"стоп"}). */
    private fun partialText(json: String): String =
        runCatching { NovaJson.parseToJsonElement(json).jsonObject["partial"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            .getOrDefault("")

    /** Итог фразы: только слово остановки и с уверенностью распознавателя — иначе это эхо или шум. */
    private fun heardStop(json: String): Boolean {
        val obj = runCatching { NovaJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return false
        val text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!StopWords.isStop(text)) return false
        val words = runCatching { obj["result"]?.jsonArray.orEmpty() }.getOrDefault(emptyList())
        val conf = words.mapNotNull { runCatching { it.jsonObject["conf"]?.jsonPrimitive?.doubleOrNull }.getOrNull() }
        return conf.isEmpty() || conf.average() >= MIN_CONFIDENCE
    }

    /** Средняя громкость кадра (0…32767): по ней видно начало речи, даже если слова ещё не распознаны. */
    private fun rms(buffer: ShortArray, n: Int): Double {
        var sum = 0.0
        for (i in 0 until n) { val v = buffer[i].toDouble(); sum += v * v }
        return kotlin.math.sqrt(sum / n.coerceAtLeast(1))
    }

    companion object {
        private const val TAG = "StopWord"
        private const val MIN_CONFIDENCE = 0.65
        /**
         * Нижний порог речи: тише этого — шум комнаты, а не голос.
         * На телефоне тихая комната даёт 10–200, эхо собственной речи после эхоподавления — до 300,
         * а голос человека рядом — от тысячи. Порог ниже 300 пропускал бы шипение микрофона.
         */
        private const val MIN_RMS = 300.0
        /** Как часто писать в лог уровень микрофона и услышанное — для разбора «не перебивается». */
        private const val DIAG_MS = 800L
        /** Сколько кадров подряд должно быть громко: ~200 мс при кадре 30–40 мс. */
        private const val SPEECH_FRAMES = 6
        /** Сколько кадров живого голоса нужно, чтобы поверить слову остановки: ~120 мс. */
        private const val VOICE_FRAMES = 3
        /** Сколько ждём конца слова после живого голоса: итог распознавателя приходит с задержкой ~0,5 с. */
        private const val VOICE_AFTER_MS = 1500L
        /** Сколько не слушаем команды в начале фразы: эхо атаки и разогрев эхоподавления. */
        private const val GRACE_MS = 700L
    }
}
