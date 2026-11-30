package ai.nova.desktop.llm

import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.zip.ZipInputStream

/**
 * Скачивание больших файлов (модель 0,8–1,9 ГБ, архив llama.cpp): во временный `.part`,
 * продолжение с места обрыва и проверка sha256 перед использованием.
 * Обрыв связи или битый файл — понятная ошибка, а не падение при запуске.
 */
object Downloader {
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(20))
        .build()

    /**
     * Скачать [urls] (зеркала по порядку) в [target], проверив sha256.
     * [onProgress] получает (скачано, всего) — для полоски в настройках.
     */
    suspend fun fetch(
        urls: List<String>,
        target: File,
        sha256: String,
        expectedSize: Long = 0,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        if (target.exists()) {
            if (expectedSize > 0 && target.length() != expectedSize || !sha256Matches(target, sha256)) {
                Logger.w("LocalLlm", "Файл ${target.name} не сошёлся по контрольной сумме — качаю заново")
                target.delete()
            } else {
                onProgress(target.length(), target.length())
                return@withContext target
            }
        }
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        var lastError: Exception? = null
        for (url in urls) {
            try {
                download(url, part, sha256, expectedSize, onProgress)
                if (!sha256Matches(part, sha256)) {
                    part.delete()
                    throw IllegalStateException("Файл скачался битым — проверьте интернет и попробуйте ещё раз.")
                }
                if (expectedSize > 0 && part.length() != expectedSize) {
                    part.delete()
                    throw IllegalStateException("Скачалось ${part.length()} байт вместо $expectedSize — попробуйте ещё раз.")
                }
                if (!part.renameTo(target)) { target.delete(); part.renameTo(target) }
                return@withContext target
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("LocalLlm", "Не скачалось с $url", e)
                lastError = e
            }
        }
        throw IllegalStateException("Не удалось скачать файл: ${lastError?.message ?: "нет связи"}", lastError)
    }

    private fun download(url: String, part: File, sha256: String, expectedSize: Long, onProgress: (Long, Long) -> Unit) {
        var have = if (part.exists()) part.length() else 0L
        if (expectedSize in 1..have) { part.delete(); have = 0 }
        val request = HttpRequest.newBuilder(URI(url))
            .timeout(Duration.ofMinutes(30))
            .header("User-Agent", "Nova-Desktop")
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .GET()
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() !in 200..299) {
            throw IllegalStateException("Сервер ответил ${response.statusCode()}")
        }
        // Сервер не умеет докачку — начинаем файл сначала.
        val append = have > 0 && response.statusCode() == 206
        if (!append) have = 0
        val total = response.headers().firstValueAsLong("content-length").orElse(0) + have
        var lastAt = 0L
        val startedAt = System.currentTimeMillis()
        val startedWith = have
        java.io.FileOutputStream(part, append).buffered().use { out ->
            response.body().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    have += n
                    val now = System.currentTimeMillis()
                    if (now - lastAt > 200) {
                        lastAt = now
                        onProgress(have, if (total > 0) total else expectedSize)
                    }
                }
            }
        }
        onProgress(have, if (total > 0) total else have)
        val secs = (System.currentTimeMillis() - startedAt) / 1000.0
        if (secs > 0) {
            Logger.i("LocalLlm", "${part.name}: скачано ${(have - startedWith) / 1024 / 1024} МБ за ${"%.0f".format(secs)} с")
        }
    }

    fun sha256Matches(file: File, expected: String): Boolean = runCatching {
        sha256(file).equals(expected, ignoreCase = true)
    }.getOrDefault(false)

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Распаковать архив llama.cpp: zip — сами, tar.gz — системным tar (он есть и в Windows 10+, и в macOS). */
    suspend fun extract(archive: File, dest: File, kind: Archive) = withContext(Dispatchers.IO) {
        dest.mkdirs()
        when (kind) {
            Archive.ZIP -> ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val out = File(dest, entry.name)
                    // Защита от «..\..\windows\system32» в чужом архиве.
                    if (!out.canonicalPath.startsWith(dest.canonicalPath)) continue
                    if (entry.isDirectory) { out.mkdirs(); continue }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
            Archive.TAR_GZ -> {
                val p = ProcessBuilder("tar", "-xzf", archive.absolutePath, "-C", dest.absolutePath)
                    .redirectErrorStream(true).start()
                val log = p.inputStream.bufferedReader().readText()
                if (!p.waitFor(5, java.util.concurrent.TimeUnit.MINUTES) || p.exitValue() != 0) {
                    throw IllegalStateException("Не удалось распаковать архив: ${log.take(300)}")
                }
            }
        }
    }
}
