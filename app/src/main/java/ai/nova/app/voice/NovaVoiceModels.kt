package ai.nova.app.voice

import android.content.Context
import ai.nova.core.nlp.Gender
import ai.nova.core.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Словарь произношения espeak-ng, на котором обучен голос. В одном процессе sherpa-onnx живёт только один. */
enum class VoiceFamily {
    /** Стандартный словарь Piper: официальные голоса, ударения не понимает, мягкие н/л теряет. */
    PIPER,
    /** Словарь mitrokun/espeak-ng-data: ударения через U+0301, йотированные и мягкие фонемы. */
    NOVA,
}

/**
 * С каким словарём работает процесс синтеза. espeak-ng внутри sherpa-onnx читает словарь один раз
 * на процесс, поэтому и семейство, и версия словаря фиксируются до перезапуска приложения.
 */
data class VoiceProcessKey(val family: VoiceFamily, val dict: String?) {
    companion object {
        /** У классических голосов словарь одинаковый и лежит в их же архиве. */
        val PIPER = VoiceProcessKey(VoiceFamily.PIPER, "piper")
    }
}

/**
 * Встроенные русские голоса Нова (Piper VITS для sherpa-onnx).
 *
 * Два поколения. Классические ([VoiceFamily.PIPER]) приходят одним архивом из служебного релиза voices-v1.
 * Новые ([VoiceFamily.NOVA]) собираются на телефоне из закреплённых файлов: модель с HuggingFace,
 * словарь произношения закреплённой версии, базовые файлы espeak из ресурсов приложения; `tokens.txt`
 * и метаданные sherpa-onnx дописываются здесь же. Всё проверяется по sha256 — подменённый или
 * повреждённый файл не установится.
 *
 * Словарь произношения — часть пакета голоса: он скачивается один раз в общий кэш версии и
 * раскладывается в каталог каждого голоса. Поэтому новый словарь (исправленные ударения, имена)
 * попадает только в новые голоса, а уже скачанные продолжают звучать так, как их обучали.
 */
class NovaVoiceModels(private val context: Context) {
    /** Файл голоса или словаря на сервере: адрес закреплён за версией, сумма известна заранее. */
    data class RemoteFile(val url: String, val sha256: String, val bytes: Long, val name: String = url.substringAfterLast('/'))

    /**
     * Словарь произношения, на котором обучен голос. Версия живёт в пакете голоса, а не в общих
     * настройках: обновление словаря в каталоге не меняет произношение уже скачанных голосов.
     */
    data class VoiceDict(val version: String, val files: List<RemoteFile>, val note: String = "") {
        val bytes: Long get() = files.sumOf { it.bytes }
        val id: String get() = "dict-$version"
    }

    data class Voice(
        val id: String,
        val title: String,
        val subtitle: String,
        val family: VoiceFamily,
        /** Для PIPER — один zip; для NOVA — .onnx и .onnx.json. */
        val files: List<RemoteFile>,
        /** Словарь произношения нового поколения: скачивается и остаётся в пакете голоса. */
        val dict: VoiceDict? = null,
    ) {
        /** Род голоса берётся из подписи каталога («Мужской», «Женский, мягкий»), чтобы не дублировать данные. */
        val gender: Gender get() = if (subtitle.startsWith("Мужской", ignoreCase = true)) Gender.MASCULINE else Gender.FEMININE

        /** Сколько скачать (без словаря — он качается один раз на версию и общий для голосов этой версии). */
        val bytes: Long get() = files.sumOf { it.bytes }
        val folder get() = "vits-piper-ru_RU-$id-medium"
        val modelFile get() = if (family == VoiceFamily.PIPER) "ru_RU-$id-medium.onnx" else "model.onnx"

        /** С каким словарём голос встанет после скачивания (у скачанного версия читается из его пакета). */
        val catalogKey: VoiceProcessKey
            get() = when (family) {
                VoiceFamily.PIPER -> VoiceProcessKey.PIPER
                VoiceFamily.NOVA -> VoiceProcessKey(VoiceFamily.NOVA, dict?.version ?: "none")
            }
    }

    sealed interface State {
        data object Missing : State
        data class Downloading(val progress: Float) : State
        data object Installing : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val root = File(context.filesDir, "nova-voice")
    private val mutex = Mutex()
    private val states = VOICES.associate { it.id to MutableStateFlow<State>(if (isReady(it.id)) State.Ready else State.Missing) }

    fun state(id: String): StateFlow<State> = (states[id] ?: states.getValue(DEFAULT)).asStateFlow()

    fun voice(id: String): Voice = VOICES.firstOrNull { it.id == id } ?: VOICES.first { it.id == DEFAULT }

    /** Каталог с моделью: у классических — внутри распакованного архива, у новых — корень голоса. */
    fun dir(id: String): File {
        val v = voice(id)
        return if (v.family == VoiceFamily.PIPER) File(File(root, id), v.folder) else File(root, id)
    }

    /** Каталог espeak-ng-data внутри пакета голоса: словарь всегда едет вместе с голосом. */
    fun espeakData(id: String): File = File(dir(id), DATA)

    /** Скачанный словарь версии: качается один раз, дальше раскладывается по пакетам голосов. */
    private fun cacheDir(version: String): File = File(root, "$CACHE/$version")

    /** Словарь версии полностью в кэше и не помечен как недокачанный. */
    private fun cacheReady(dict: VoiceDict): Boolean {
        val d = File(cacheDir(dict.version), DATA)
        if (File(cacheDir(dict.version), INCOMPLETE).exists()) return false
        return dict.files.all { File(d, it.name).isFile } && BASE_FILES.all { File(d, it).isFile } &&
            File(d, MARKER).readTextOrVersion() == dict.version
    }

    private fun File.readTextOrVersion(): String? = runCatching { if (isFile) readText().trim() else null }.getOrNull()

    /**
     * Версия словаря, который лежит в пакете голоса: её записываем при установке. Голос, скачанный раньше,
     * остаётся на своём словаре, даже если в каталоге уже новая версия, — поэтому читаем метку, а не каталог.
     */
    fun installedDict(id: String): String? {
        val v = voice(id)
        val d = espeakData(id)
        if (v.family == VoiceFamily.PIPER) return VoiceProcessKey.PIPER.dict.takeIf { d.isDirectory }
        val files = v.dict?.files ?: return null
        if (!files.all { File(d, it.name).isFile } || !BASE_FILES.all { File(d, it).isFile }) return null
        return File(d, MARKER).readTextOrVersion()
    }

    /** У голоса свой словарь на месте. */
    fun dictReady(id: String): Boolean = installedDict(id) != null

    /** Версия словаря, на котором голос реально скачан (`null` — ещё не скачан). */
    fun dictVersion(id: String): String? = installedDict(id)

    /**
     * С каким словарём заговорит голос. Версия берётся из пакета: если каталог обновил словарь, а голос
     * скачан раньше, он всё равно звучит на своём — и перезапуск нужен только при смене этого словаря.
     */
    fun processKey(id: String): VoiceProcessKey {
        val v = voice(id)
        return when (v.family) {
            VoiceFamily.PIPER -> VoiceProcessKey.PIPER
            VoiceFamily.NOVA -> VoiceProcessKey(VoiceFamily.NOVA, installedDict(id) ?: v.dict?.version)
        }
    }

    fun isReady(id: String): Boolean {
        val v = voice(id)
        val d = dir(id)
        if (!File(d, v.modelFile).isFile || !File(d, "tokens.txt").isFile || File(root, "$id/$INCOMPLETE").exists()) return false
        return dictReady(id)
    }

    fun anyReady(): Boolean = VOICES.any { isReady(it.id) }

    /** Выбранный голос, а если он не скачан — любой уже скачанный (чтобы смена голоса по умолчанию не оставила без голоса). */
    fun effective(id: String): String = if (isReady(id)) id else VOICES.firstOrNull { isReady(it.id) }?.id ?: id

    /**
     * Голоса, подходящие к роду имени ассистента: мужское имя — только мужские, женское — только женские.
     * Род не определился — показываем все, чтобы не отнимать выбор.
     */
    fun forGender(gender: Gender): List<Voice> = when {
        gender.isMasculine -> VOICES.filter { it.gender.isMasculine }
        gender.isFeminine -> VOICES.filter { it.gender.isFeminine }
        else -> VOICES
    }

    /** Голос соответствует роду имени? Если род не определён — подходит любой. */
    fun matches(id: String, gender: Gender): Boolean {
        if (gender == Gender.NEUTRAL) return true
        return voice(id).gender == gender
    }

    /**
     * Чем реально озвучивать: выбранный голос главнее рода (человек мог скачать его раньше),
     * иначе — скачанный голос нужного рода, иначе любой скачанный (лучше голос другого рода, чем молчание).
     */
    fun effectiveFor(id: String, gender: Gender): String {
        if (isReady(id)) return id
        if (gender != Gender.NEUTRAL) forGender(gender).firstOrNull { isReady(it.id) }?.let { return it.id }
        return VOICES.firstOrNull { isReady(it.id) }?.id ?: id
    }

    /** Голос, который логично поставить при смене рода имени: скачанный подходящий, иначе первый подходящий. */
    fun defaultFor(gender: Gender): Voice {
        val list = forGender(gender)
        return list.firstOrNull { isReady(it.id) } ?: list.firstOrNull() ?: voice(DEFAULT)
    }

    /**
     * Голос из прошлых версий, которого больше нет в каталоге (любительские «Вера», «Соня», «Ася»):
     * файлы занимают по 67 МБ и больше не используются — удаляем, когда есть чем говорить.
     */
    fun pruneRetired() {
        root.listFiles().orEmpty().filter { it.isDirectory && retiredDir(it) }.forEach { it.deleteRecursively() }
    }

    private fun retiredDir(dir: File): Boolean = dir.name !in VOICES.map { it.id } && !dir.name.startsWith("dict")

    /** Выбран голос, которого в каталоге уже нет. */
    fun isRetired(id: String): Boolean = VOICES.none { it.id == id }

    /** Остались файлы убранных голосов — человек пользовался голосом Нова, и без замены его оставлять нельзя. */
    fun hasRetiredFiles(): Boolean = root.listFiles().orEmpty().any { it.isDirectory && retiredDir(it) }

    /** Голоса семейства, скачанные на телефон. */
    fun ready(family: VoiceFamily): List<Voice> = VOICES.filter { it.family == family && isReady(it.id) }

    /** Скачанный голос с тем же словарём (и по возможности того же рода) — чем говорить, если выбранный сейчас нельзя. */
    fun fallback(key: VoiceProcessKey, gender: Gender): Voice? =
        VOICES.filter { processKey(it.id) == key && isReady(it.id) }
            .let { list -> list.firstOrNull { matches(it.id, gender) } ?: list.firstOrNull() }

    /**
     * Что скачивать при первой настройке: выбранный голос, если он подходит по роду имени, иначе — лучший
     * голос нужного рода. Раньше для «Новы» качался мужской «Денис» из настроек по умолчанию.
     */
    fun forDownload(id: String, gender: Gender): String = if (matches(id, gender)) id else defaultFor(gender).id

    suspend fun download(id: String): Boolean = mutex.withLock {
        val v = voice(id)
        val state = states.getValue(v.id)
        if (isReady(v.id)) { state.value = State.Ready; return@withLock true }
        withContext(Dispatchers.IO) {
            val target = File(root, v.id)
            try {
                root.mkdirs()
                migrateDicts()
                val dict = v.dict
                val dictBytes = dict?.takeIf { !cacheReady(it) }?.bytes ?: 0L
                // Место нужно на модель, на её распаковку (примерно столько же) и на словарь версии в кэше.
                // Словарь потом копируется в пакет голоса: около 10 МБ на голос — цена того, что голос
                // не меняет произношение, когда в каталоге появляется исправленный словарь.
                val need = v.bytes * 2 + dictBytes
                if (root.usableSpace in 1..need) error("не хватает места на телефоне: нужно ${need / 1_000_000} МБ")
                val total = v.bytes + dictBytes
                var done = 0L
                fun progress(fileDone: Long) { state.value = State.Downloading(((done + fileDone).toFloat() / total).coerceIn(0f, 1f)) }
                state.value = State.Downloading(0f)
                if (dict != null && !cacheReady(dict)) {
                    installCache(dict) { progress(it) }
                    done += dictBytes
                }
                val parts = v.files.map { f -> f to File(root, "${v.id}.${f.name}.part") }
                for ((f, part) in parts) {
                    fetch(f, part) { progress(it) }
                    if (sha256(part) != f.sha256) throw Corrupt("файл ${f.name} повреждён — скачаю заново", part)
                    done += f.bytes
                }
                state.value = State.Installing
                target.deleteRecursively(); target.mkdirs()
                File(target, INCOMPLETE).createNewFile()
                if (v.family == VoiceFamily.PIPER) {
                    unzip(parts.single().second, target)
                } else {
                    installNova(v, parts.associate { it.first.name to it.second }, target)
                    packageDict(v, target)
                }
                File(target, INCOMPLETE).delete()
                parts.forEach { it.second.delete() }
                if (!isReady(v.id)) error("голос не распаковался")
                state.value = State.Ready
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Голос ${v.id} не скачан", e)
                // Скачанное не выбрасываем: при повторной попытке докачаем с того же места; битый файл — заново.
                if (e is Corrupt) e.file.delete()
                target.deleteRecursively()
                state.value = State.Failed(
                    when (e) {
                        is java.net.UnknownHostException -> "нет интернета"
                        is java.net.SocketTimeoutException -> "сервер не отвечает"
                        else -> e.message ?: "ошибка загрузки"
                    },
                )
                false
            }
        }
    }

    /** Словарь версии в общий кэш: пять файлов mitrokun/espeak-ng-data плюс базовые файлы espeak из ресурсов. */
    private fun installCache(dict: VoiceDict, progress: (Long) -> Unit) {
        val dir = cacheDir(dict.version)
        val data = File(dir, DATA)
        dir.deleteRecursively(); data.mkdirs()
        File(dir, INCOMPLETE).createNewFile()
        var done = 0L
        for (f in dict.files) {
            val part = File(root, "dict.${f.name}.part")
            fetch(f, part) { progress(done + it) }
            if (sha256(part) != f.sha256) throw Corrupt("словарь ${f.name} повреждён — скачаю заново", part)
            if (!part.renameTo(File(data, f.name))) { part.copyTo(File(data, f.name), overwrite = true); part.delete() }
            done += f.bytes
        }
        for (asset in BASE_FILES) {
            val out = File(data, asset); out.parentFile?.mkdirs()
            context.assets.open("$ESPEAK_BASE/$asset").use { input -> FileOutputStream(out).use { input.copyTo(it, BUFFER) } }
        }
        File(data, MARKER).writeText(dict.version)
        File(dir, INCOMPLETE).delete()
        if (!cacheReady(dict)) error("словарь произношения не установился")
    }

    /**
     * Копия словаря в пакет голоса: голос остаётся со своим словарём, даже если кэш потом обновится или исчезнет.
     * Жёсткие ссылки не используем — SELinux не даёт приложению создавать их в /data (проверено на телефоне),
     * поэтому это копия примерно на 11 МБ на голос.
     */
    private fun packageDict(v: Voice, target: File) {
        val dict = v.dict ?: return
        val from = File(cacheDir(dict.version), DATA)
        val to = File(target, DATA)
        to.deleteRecursively(); to.mkdirs()
        for (name in dict.files.map { it.name } + BASE_FILES) {
            val src = File(from, name)
            val dst = File(to, name)
            dst.parentFile?.mkdirs()
            if (src.isDirectory) src.copyRecursively(dst, overwrite = true) else src.copyTo(dst, overwrite = true)
        }
        File(to, MARKER).writeText(dict.version)
    }

    /** Старый общий словарь → кэш версии: перенос без повторного скачивания 65 МБ. */
    private fun adoptLegacyDict() {
        val legacy = File(root, "$DICT_DIR-$NOVA_DICT_VERSION")
        if (!File(legacy, DATA).isDirectory) return
        val cache = cacheDir(NOVA_DICT_V1.version)
        if (File(cache, DATA).isDirectory) { legacy.deleteRecursively(); return }
        cache.parentFile?.mkdirs()
        if (!legacy.renameTo(cache)) {
            File(legacy, DATA).copyRecursively(File(cache, DATA), overwrite = true)
            legacy.deleteRecursively()
        }
        val data = File(cache, DATA)
        // В старом каталоге не было метки версии — ставим её сами, иначе словарь считается недокачанным.
        if (NOVA_DICT_V1.files.all { File(data, it.name).isFile } && BASE_FILES.all { File(data, it).isFile }) {
            File(cache, INCOMPLETE).delete()
            File(data, MARKER).writeText(NOVA_DICT_V1.version)
        } else {
            cache.deleteRecursively()
        }
    }

    /**
     * Словари прошлых версий: раньше словарь второго поколения был один на все голоса и лежал отдельно.
     * Переносим его в кэш и раскладываем в пакеты уже скачанных голосов, иначе после обновления человек
     * остался бы без голоса и качал бы 65 МБ заново.
     */
    fun migrateDicts() {
        if (root.mkdirs()) Logger.i(TAG, "каталог голосов создан")
        adoptLegacyDict()
        for (v in VOICES) {
            val dict = v.dict ?: continue
            val d = dir(v.id)
            if (!File(d, v.modelFile).isFile || !File(d, "tokens.txt").isFile) continue
            if (dictReady(v.id) || !cacheReady(dict)) continue
            // Файлы голоса уже на месте — не трогаем .incomplete, досыпаем только словарь.
            packageDict(v, d)
            Logger.i(TAG, "Словарь ${dict.version} разложен в пакет голоса ${v.id}")
        }
        // Словарь переехал — голос снова готов, и в настройках это должно быть видно без перезапуска.
        for (v in VOICES) if (isReady(v.id)) states[v.id]?.value = State.Ready
    }

    /**
     * Голос второго поколения из сырых файлов Piper: модель с метаданными sherpa-onnx, `tokens.txt`
     * из карты фонем (как делает конвертер sherpa-onnx; многосимвольные английские дифтонги пропускаем —
     * sherpa читает по одному символу на строку, а русскому словарю они не нужны).
     */
    private fun installNova(v: Voice, parts: Map<String, File>, target: File) {
        val jsonPart = parts.values.first { it.name.endsWith(".onnx.json.part") }
        val onnxPart = parts.values.first { it.name.endsWith(".onnx.part") }
        val json = org.json.JSONObject(jsonPart.readText())
        val model = File(target, v.modelFile)
        if (!onnxPart.renameTo(model)) { onnxPart.copyTo(model, overwrite = true) }
        OnnxMetadata.append(model, OnnxMetadata.piper(json.getJSONObject("audio").getInt("sample_rate"), json.optJSONObject("espeak")?.optString("voice", "ru") ?: "ru"))
        jsonPart.copyTo(File(target, "${v.modelFile}.json"), overwrite = true)
        val map = json.getJSONObject("phoneme_id_map")
        File(target, "tokens.txt").bufferedWriter().use { w ->
            for (sym in map.keys()) {
                if (sym.codePointCount(0, sym.length) != 1) continue
                val ids = map.getJSONArray(sym)
                for (i in 0 until ids.length()) w.write("$sym ${ids.getInt(i)}\n")
            }
        }
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
        states[id]?.value = State.Missing
    }

    /** Обрыв при загрузке: качать заново, а не докачивать битое. */
    private class Corrupt(message: String, val file: File) : Exception(message)

    /**
     * Качает архив голоса, продолжая с места обрыва: сервер отдаёт остаток по Range,
     * поэтому прерванная загрузка не начинается с нуля.
     */
    private fun fetch(v: RemoteFile, out: File, progress: (Long) -> Unit) {
        var done = if (out.isFile) out.length() else 0L
        if (done > v.bytes) { out.delete(); done = 0 }
        if (done == v.bytes && done > 0) return
        var conn = open(v.url, done)
        repeat(5) {
            if (conn.responseCode in 300..399) {
                val next = conn.getHeaderField("Location") ?: error("редирект без адреса")
                conn.disconnect()
                conn = open(URL(URL(v.url), next).toString(), done)
            }
        }
        if (conn.responseCode == 416) { out.delete(); done = 0; conn.disconnect(); conn = open(v.url) }
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        // Сервер проигнорировал Range — начинаем архив заново.
        val append = done > 0 && conn.responseCode == 206
        if (!append) done = 0
        var read = done
        var last = read
        conn.inputStream.use { input ->
            FileOutputStream(out, append).use { output ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    read += n
                    if (read - last >= v.bytes / 100) { last = read; progress(read) }
                }
            }
        }
        conn.disconnect()
    }

    private fun open(url: String, from: Long = 0): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 60_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "NovaAssistant")
        if (from > 0) setRequestProperty("Range", "bytes=$from-")
        connect()
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(BUFFER)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun unzip(zip: File, target: File) {
        val base = target.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered(BUFFER)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val out = File(target, e.name)
                // Защита от zip slip: только внутри каталога голоса.
                if (!out.canonicalPath.startsWith(base)) error("некорректный архив")
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { z.copyTo(it, BUFFER) }
                }
                e = z.nextEntry
            }
        }
    }

    companion object {
        private const val TAG = "NovaVoice"
        private const val REPO = "Lucky2356/loli_ai"
        private const val RELEASE = "voices-v1"
        private const val INCOMPLETE = ".incomplete"
        private const val BUFFER = 64 * 1024
        private const val ESPEAK_BASE = "espeak-base"
        /** Каталог со словарём внутри пакета голоса и внутри кэша версии. */
        private const val DATA = "espeak-ng-data"
        /** Файл-метка версии словаря: по нему видно, что голос остался на своём словаре. */
        private const val MARKER = ".nova-dict"
        private const val CACHE = "dict-cache"
        /** Раньше словарь лежал отдельно и был общим — старые каталоги переносим в кэш. */
        private const val DICT_DIR = "dict-nova"
        /** Базовые файлы espeak, которых нет в репозитории mitrokun: берём из ресурсов приложения. */
        private val BASE_FILES = listOf("intonations", "en_dict", "lang/zle/ru")

        /** Словарь произношения: закреплённый коммит mitrokun/espeak-ng-data (12.11.2026) — файлы в репозитории меняются еженедельно. */
        const val NOVA_DICT_VERSION = "342474b"
        private const val DICT_BASE = "https://raw.githubusercontent.com/mitrokun/espeak-ng-data/342474b9fb6291085e10648ac0f9b84dcf68f028/espeak-ng-data"

        /**
         * Первый словарь нового поколения. Следующая версия с исправленными ударениями имён — отдельный
         * [VoiceDict] со своим закреплённым коммитом: она прописывается новым голосам в каталоге,
         * а уже скачанные остаются на [NOVA_DICT_V1] и не меняют звучание.
         */
        val NOVA_DICT_V1 = VoiceDict(
            NOVA_DICT_VERSION,
            listOf(
                RemoteFile("$DICT_BASE/ru_dict", "61f53c8d9f8d418688a5278fb2aa7def1bd96ba9c4695500ad93a0363e6a8391", 9_023_052),
                RemoteFile("$DICT_BASE/phondata", "74f2f4f74e2e4fa2ff0848c9b183eb0cc105fac45634d2813e61e08a92872d1f", 554_740),
                RemoteFile("$DICT_BASE/phontab", "1bca6ff15224faf125a3545d7c991cca512150ba936eb2f92cecf23951d5f101", 61_740),
                RemoteFile("$DICT_BASE/phonindex", "5b11175c3e8a0063dbf9ce2fb7f72e8a525b0d53223193b1485e606d9e0e4ad7", 48_226),
                RemoteFile("$DICT_BASE/phondata-manifest", "d692a0f9fa209dfd1e82baf5a096046074bdbd7992732d0c8130401dd3dcc22a", 21_866),
            ),
            note = "ударения через U+0301, мягкие и йотированные согласные",
        )

        /** Модели второго поколения: закреплённый коммит rraaww/ru_piper (17.10.2026, Apache-2.0). */
        private const val HF = "https://huggingface.co/rraaww/ru_piper/resolve/ba4a8c784ff536f71e4dd48bd6815092fb02cd65"
        private const val JSON_166 = "dd8369fc866268211807d119215033a4189113bc7384df34075e03c8bed1bb01"
        private const val JSON_161 = "67f1ea8d21a2ddcb7cf60a4f60f8e35a613cc33f0378dff093a7aa8c2b85c13e"
        private fun nova(id: String, title: String, subtitle: String, file: String, onnxSha: String, onnxBytes: Long, jsonSha: String, jsonBytes: Long) = Voice(
            id, title, subtitle, VoiceFamily.NOVA,
            listOf(RemoteFile("$HF/$file.onnx", onnxSha, onnxBytes), RemoteFile("$HF/$file.onnx.json", jsonSha, jsonBytes)),
            dict = NOVA_DICT_V1,
        )
        private fun piper(id: String, title: String, subtitle: String, sha: String, bytes: Long) = Voice(
            id, title, subtitle, VoiceFamily.PIPER,
            listOf(RemoteFile("https://github.com/$REPO/releases/download/$RELEASE/loli-voice-ru-$id.zip", sha, bytes)),
        )

        /**
         * Голос по умолчанию — женский: при первом запуске ассистента зовут «Нова», и он говорит о себе
         * в женском роде. Для мужского имени [effectiveFor] подберёт мужской голос.
         * «Алёна» — лучший по замеру на телефоне (синтез → Vosk): меньше всего ошибок, особенно на мягких согласных.
         */
        const val DEFAULT = "alena"

        /**
         * Сначала второе поколение (словарь с ударениями и мягкими согласными), затем классические голоса Piper.
         * Порядок внутри семейства — по качеству на замере; у новых указано, на скольких записях обучена модель.
         */
        val VOICES = listOf(
            nova("alena", "Алёна", "Женский, спокойный", "ru_RU-sova200-medium", "f8f16aa1f69ea7086d5fb65b3028ec17542099475f8103f30c0b0a6fb8b8ac2f", 63_516_201, JSON_166, 5074),
            nova("katya", "Катя", "Женский, низкий", "ru_RU-kat580-medium", "7d5de54a44bd6df461d1abf3a3c2ca9f31ad1eda7207112b29b399a4487205dc", 63_516_201, JSON_166, 5074),
            nova("vera", "Вера", "Женский, мягкий", "ru_RU-terra5871-medium", "edf8010bf52550896347b074eaee969dc8efec72cf116cdb10db7d54a84473e8", 63_516_050, JSON_161, 4896),
            nova("liza", "Лиза", "Женский, высокий", "ru_RU-april682-medium", "e30fded29ef13aac1fffc4587e1c86c8401395ece7a0030494c94b572604ed79", 63_516_201, JSON_166, 5074),
            nova("anton", "Антон", "Мужской, ровный", "ru_RU-sushkov_v4-medium", "5f0a226b4069a7c70fcbc01db9eb24ae5a791915e5d4b4e0af610d4c2e76e9b6", 63_516_050, "51233e4c28e81a105070c1282e1b65e1753193881aebf7cfddfa35696b31769b", 4897),
            nova("gleb", "Глеб", "Мужской, низкий", "ru_RU-nara426-medium", "a312f04cab83449fad0b92a8ec4b50271be264dc28568f34a58a86431b691a09", 63_516_201, JSON_166, 5074),
            nova("igor", "Игорь", "Мужской, мягкий", "ru_RU-igm3804-medium", "083551f346303f76872eb5f1d324683ee6aa4e948f6cc28526a6c35aa60abb63", 63_516_201, JSON_161, 4896),
            piper("irina", "Ирина", "Женский", "7f8b6410559edad2dcfab7fa4813f0c4a09b12748edbe584397b6b5fc62a9782", 67_404_557),
            piper("denis", "Денис", "Мужской", "8bcfc5cea11b0d943d03f6b4d4da0eacf8b5ec2af5c35ff021a03c65b16c2138", 67_424_164),
            piper("dmitri", "Дмитрий", "Мужской", "bc5dedfdd158fed88391db3645fe13a4e93eebfb6bb2ab238b13ce9bd52bc52d", 67_424_225),
            piper("ruslan", "Руслан", "Мужской", "ac37cb0ce13b7ad0d4f11075262d51c312d9b0956f0f9014adad078deff84120", 67_425_668),
        )
    }
}
