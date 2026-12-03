package ai.nova.desktop

import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Обновление Windows-версии без перекачивания и переустановки вручную:
 * скачали установщик → сверили SHA-256 → поставили его поверх → программа вернулась сама.
 *
 * Записи и настройки живут в папке данных пользователя, поэтому установка поверх ничего не стирает.
 */
object DesktopInstaller {
    private const val TAG = "Updates"

    fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /** Файл установщика, скачанный в прошлый раз: повторное «Обновить» не качает его заново. */
    fun cachedInstaller(version: String): File = File(
        File(System.getProperty("java.io.tmpdir"), "nova-update"),
        "nova-$version-windows-x64.msi",
    )

    /**
     * Скачивает установщик и сверяет контрольную сумму.
     *
     * [expected] — SHA-256 из GitHub (поле digest ассета или файл SHA256SUMS.txt). Без суммы
     * установка не начинается: подменённый по дороге файл иначе поставился бы молча.
     */
    suspend fun download(url: String, expected: String, version: String, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val target = cachedInstaller(version)
            val digest = expected.substringAfter("sha256:", expected).replace(" ", "").lowercase()
            if (digest.length != 64) error("у файла обновления нет контрольной суммы — обновление отменено")
            if (target.isFile && sha256(target) == digest) return@withContext target

            target.parentFile?.mkdirs()
            val part = File(target.parentFile, "${target.name}.part")
            part.delete()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NovaAssistant")
            }
            try {
                if (conn.responseCode !in 200..299) error("сервер ответил ${conn.responseCode}")
                val total = conn.contentLengthLong
                var read = 0L
                var reported = 0f
                val sum = MessageDigest.getInstance("SHA-256")
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sum.update(buf, 0, n)
                            read += n
                            val p = if (total > 0) (read.toFloat() / total).coerceIn(0f, 1f) else 0f
                            if (p - reported >= 0.01f) { reported = p; onProgress(p) }
                        }
                    }
                }
                val actual = sum.digest().joinToString("") { "%02x".format(it) }
                if (actual != digest) {
                    part.delete()
                    error("контрольная сумма не совпала — файл повреждён или подменён, обновление отменено")
                }
            } finally {
                conn.disconnect()
            }
            target.delete()
            part.renameTo(target)
            target
        }

    /**
     * Запускает тихую установку поверх и перезапуск программы. Сначала выходим сами:
     * Windows не даст обновить файлы работающего приложения.
     */
    fun installAndRestart(installer: File, exePath: String, onExit: () -> Unit) {
        if (!isWindows()) error("обновление устанавливается только в Windows-версии Нова")
        val exe = exePath.takeIf { it.isNotBlank() && File(it).isFile }
            ?: error("не удалось найти запущенную программу — обновите вручную из релиза")
        val script = File(installer.parentFile, "apply-update.cmd")
        // Установщик ставит MSI поверх, /passive — без вопросов, но с полоской прогресса Windows.
        script.writeText(
            """
            @echo off
            rem Ждём, пока Нова закроет свои файлы, ставим обновление и запускаем её снова.
            timeout /t 2 /nobreak >nul
            msiexec /i "$installer" /passive /norestart
            start "" "$exe"
            """.trimIndent(),
            Charsets.UTF_8,
        )
        Logger.i(TAG, "запуск установки обновления: ${installer.name}")
        ProcessBuilder("cmd", "/c", "start", "", "/min", script.absolutePath)
            .redirectErrorStream(true)
            .start()
        onExit()
    }

    fun sha256(file: File): String {
        val sum = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                sum.update(buf, 0, n)
            }
        }
        return sum.digest().joinToString("") { "%02x".format(it) }
    }

    /** SHA-256 файла с кодом программы: меняется в каждом релизе, в отличие от версии и пути. */
    fun codeDigest(): Pair<String, String>? = runCatching {
        val path = AppVersion::class.java.protectionDomain?.codeSource?.location?.toURI() ?: return null
        val file = File(path)
        if (!file.isFile) return null
        sha256(file) to file.name
    }.getOrElse {
        if (it is CancellationException) throw it
        Logger.w(TAG, "не удалось посчитать контрольную сумму программы", it)
        null
    }
}
