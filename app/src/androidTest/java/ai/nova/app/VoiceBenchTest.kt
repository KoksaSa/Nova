package ai.nova.app

import ai.nova.app.voice.NovaVoiceModels
import ai.nova.core.voice.SpeechText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.Recognizer
import java.io.File

/**
 * Временный бенчмарк голосов v2: синтез → Vosk → доля ошибок по словам (WER) и средняя высота голоса.
 * Запуск: am instrument -e variant {std|legacy|main} -e models a,b,c
 */
@RunWith(AndroidJUnit4::class)
class VoiceBenchTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private val sentences = listOf(
        "Привет! Я Нова. Так звучит мой голос.",
        "Сегодня у вас три задачи и одно напоминание.",
        "Напомню позвонить маме завтра в десять утра.",
        "Погода в Москве: минус пять, небольшой снег, ветер слабый.",
        "Поставила будильник на семь тридцать.",
        "Вы потратили восемьсот пятьдесят рублей на продукты.",
        "Включаю радио Европа плюс.",
        "Маршрут до работы займёт сорок минут на машине.",
        "Добавила в список покупок молоко, хлеб и яйца.",
        "Через два часа у вас встреча с Дмитрием.",
        "Запомнила: ключи лежат в правом кармане куртки.",
        "Курс доллара сегодня девяносто два рубля.",
        "Спокойной ночи! Разбужу вас в восемь.",
        "Не нашла песню, назовите исполнителя иначе.",
        "Пора принять таблетку и выпить стакан воды.",
        "Самолёт вылетает из Шереметьево в полдень.",
        "Температура тридцать семь и две, стоит отдохнуть.",
        "Записала расход: пятьсот рублей на кофе.",
        "В субботу обещают дождь и сильный ветер.",
        "Таймер на десять минут запущен.",
        "Вам пришло сообщение от Марины в телеграме.",
        "Заметка сохранена в раздел идеи.",
        "До конца рабочего дня осталось два часа.",
        "Напоминание о дне рождения бабушки перенесено на пятницу.",
        "Сегодня понедельник, двадцать третье ноября.",
        "Ближайшая аптека в трёхстах метрах, работает круглосуточно.",
        "Я выключила фонарик и уменьшила громкость.",
        "Открываю карты и строю маршрут до вокзала.",
        "На этой неделе вы потратили меньше, чем на прошлой.",
        "Хорошо, отменила напоминание.",
        "Утром пробки на кольцевой, выезжайте пораньше.",
        "Рецепт борща: свёкла, капуста, картофель и говядина.",
        "Нарежьте лук и обжарьте его до золотистого цвета.",
        "Завтра первое декабря, начало зимы.",
        "Батарея заряжена на сорок процентов.",
        "Звоню Александру на мобильный.",
        "Новости: в городе открыли новую станцию метро.",
        "Ваш пульс в норме, давление сто двадцать на восемьдесят.",
        "Семь дней подряд вы выполняете привычку.",
        "Вечером встреча в кафе на улице Ленина.",
        // Мягкие согласные и ь: именно здесь стандартный словарь читает «Санка», «кон», «ден».
        "Её зовут Санька, а его — Коля.",
        "Сегодня день рождения у Оли.",
        "Конь стоит в стойле, а пень лежит у дороги.",
        "Семь дней, восемь ночей и тень от ели.",
        "Мать и дочь пошли в церковь.",
        "Ваня и Таня ждут у двери.",
        "Поставь кастрюлю на огонь и добавь соль.",
        "Ещё раз: день рождения Тани двадцатого ноября.",
        "Тёплый зелёный чай и чёрный хлеб.",
        "Осень, листья и дождь за окном.",
        "Деньги лежат в тумбочке возле кровати.",
        "Пельмени готовы, зови Сашку и Катьку.",
        "Любовь и боль идут рядом.",
        "Пьеса о вьюге и сентябре.",
        "Лень мешает учиться, а цель помогает.",
    )

    @Test
    fun bench() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val variant = args.getString("variant") ?: "std"
        val models = args.getString("models")?.split(',')?.filter { it.isNotBlank() }
            ?: File("/data/local/tmp/v2/models").list().orEmpty().sorted()
        val app = context.applicationContext as NovaApp
        val c = app.container
        c.awaitReady()
        check(c.voskModels.ensureReady(allowDownload = true)) { "нет модели Vosk" }
        val vosk = c.voskEngine.model()!!
        val data = dataDir(variant)
        println("BENCH variant=$variant data=$data")
        for (name in models) {
            val dir = File("/data/local/tmp/v2/models/$name")
            val json = JSONObject(File(dir, "$name.onnx.json").readText())
            val inf = json.optJSONObject("inference")
            // Сырой .onnx без метаданных sherpa-onnx: копируем и дописываем их (как сделает установщик).
            val model = File(context.cacheDir, "bench-models/$name.onnx")
            if (!model.isFile) { model.parentFile!!.mkdirs(); File(dir, "$name.onnx").copyTo(model); ai.nova.app.voice.OnnxMetadata.append(model, ai.nova.app.voice.OnnxMetadata.piper(json.getJSONObject("audio").getInt("sample_rate"), "ru")) }
            val tts = runCatching {
                OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(
                    model = model.absolutePath, tokens = File(dir, "tokens.txt").absolutePath, dataDir = data.absolutePath,
                    noiseScale = (inf?.optDouble("noise_scale", 0.667) ?: 0.667).toFloat(), noiseScaleW = (inf?.optDouble("noise_w", 0.8) ?: 0.8).toFloat(),
                    lengthScale = (inf?.optDouble("length_scale", 1.0) ?: 1.0).toFloat(),
                ), numThreads = 2, debug = false, provider = "cpu")))
            }.getOrElse { println("BENCH $variant $name: load failed ${it.message}"); continue }
            var errors = 0; var words = 0; var f0sum = 0.0; var f0n = 0; var secs = 0.0; var confSum = 0.0; var confN = 0; var softErr = 0; var softWords = 0
            val t0 = System.currentTimeMillis()
            try {
                for (s in sentences) {
                    val audio = tts.generate(SpeechText.forSpeech(s), 0, 1f)
                    val pcm = resample(audio.samples, audio.sampleRate, 16000)
                    secs += pcm.size / 16000.0
                    val rec = Recognizer(vosk, 16000f).apply { setWords(true) }
                    rec.acceptWaveForm(pcm, pcm.size)
                    val res = runCatching { JSONObject(rec.finalResult) }.getOrNull()
                    val heard = res?.optString("text").orEmpty()
                    res?.optJSONArray("result")?.let { arr -> for (k in 0 until arr.length()) { confSum += arr.getJSONObject(k).optDouble("conf", 0.0); confN++ } }
                    rec.close()
                    val ref = norm(s); val hyp = norm(heard)
                    val e = lev(ref, hyp); errors += e; words += ref.size
                    if (sentences.indexOf(s) >= sentences.size - 15) { softErr += e; softWords += ref.size }
                    f0(audio.samples, audio.sampleRate)?.let { f0sum += it; f0n++ }
                    if (e > ref.size / 3) println("BENCH   miss $name «$s» → «$heard»")
                }
            } finally { tts.release() }
            val rtf = (System.currentTimeMillis() - t0) / 1000.0 / secs
            println("BENCH $variant $name: WER=%.1f%% soft=%.1f%% conf=%.3f F0=%.0fHz rtf=%.2f".format(100.0 * errors / words, 100.0 * softErr / softWords, if (confN > 0) confSum / confN else 0.0, if (f0n > 0) f0sum / f0n else 0.0, rtf))
        }
    }

    private fun dataDir(variant: String): File {
        val models = NovaVoiceModels(context)
        val base = NovaVoiceModels.VOICES.firstOrNull { models.isReady(it.id) } ?: error("нет скачанного голоса для базовых файлов espeak")
        val std = File(models.dir(base.id), "espeak-ng-data")
        if (variant == "std") return std
        val out = File(context.cacheDir, "bench-$variant/espeak-ng-data")
        if (!out.isDirectory) std.copyRecursively(out, overwrite = true)
        for (n in listOf("phondata", "phondata-manifest", "phonindex", "phontab", "ru_dict")) File("/data/local/tmp/v2/dict/$variant/$n").copyTo(File(out, n), overwrite = true)
        return out
    }

    private fun norm(s: String): List<String> = s.lowercase().replace('ё', 'е').replace(Regex("""[^а-яa-z0-9 ]"""), " ").split(' ').filter { it.isNotBlank() }

    private fun lev(a: List<String>, b: List<String>): Int {
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 0..a.size) d[i][0] = i
        for (j in 0..b.size) d[0][j] = j
        for (i in 1..a.size) for (j in 1..b.size) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.size][b.size]
    }

    private fun resample(src: FloatArray, from: Int, to: Int): ShortArray {
        val n = (src.size.toLong() * to / from).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) {
            val pos = i.toDouble() * from / to
            val k = pos.toInt().coerceIn(0, src.size - 1); val k2 = (k + 1).coerceAtMost(src.size - 1)
            val v = src[k] + (src[k2] - src[k]) * (pos - k).toFloat()
            out[i] = (v.coerceIn(-1f, 1f) * 32767).toInt().toShort()
        }
        return out
    }

    /** Средняя основная частота по автокорреляции на громких кадрах (грубая оценка пола голоса). */
    private fun f0(x: FloatArray, sr: Int): Double? {
        val frame = sr / 25; val minLag = sr / 400; val maxLag = sr / 70
        val vals = ArrayList<Double>()
        var i = 0
        while (i + frame + maxLag < x.size) {
            var e = 0.0; for (k in 0 until frame) e += x[i + k] * x[i + k]
            if (e / frame > 0.001) {
                var best = 0.0; var bestLag = 0
                for (lag in minLag..maxLag) {
                    var s = 0.0; for (k in 0 until frame) s += x[i + k] * x[i + k + lag]
                    if (s > best) { best = s; bestLag = lag }
                }
                if (bestLag > 0 && best / e > 0.5) vals += sr.toDouble() / bestLag
            }
            i += frame
        }
        if (vals.size < 5) return null
        vals.sort(); return vals[vals.size / 2]
    }
}
