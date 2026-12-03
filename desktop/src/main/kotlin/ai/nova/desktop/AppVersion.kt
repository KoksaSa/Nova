package ai.nova.desktop

import java.util.Properties

/**
 * Версия установленной программы.
 *
 * Пишется в ресурсы при сборке (задача `writeVersionResource`), поэтому совпадает с версией установщика
 * даже если jpackage не передал своё свойство. Именно этой версии верит проверка обновлений: иначе
 * приложение считает себя старее, чем есть, и предлагает скачать ту же самую версию по кругу.
 */
object AppVersion {
    private const val PATH = "/ai/nova/desktop/version.properties"

    val current: String = fromResources("version")
        ?: System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() }
        ?: "dev"

    /** Короткий коммит сборки: «3.8.1 · c5ad943». Пусто у старой сборки без этих данных. */
    val commit: String = fromResources("commit").orEmpty()

    /** Путь к запущенной программе: у старой копии Nova он другой, и это видно в «О программе». */
    val path: String = System.getProperty("jpackage.app-path").orEmpty()

    /** «3.8.1 · c5ad943» — то, что показываем человеку. */
    val full: String = if (commit.isBlank()) current else "$current · $commit"

    private fun fromResources(key: String): String? = runCatching {
        AppVersion::class.java.getResourceAsStream(PATH)?.use { stream ->
            Properties().apply { load(stream) }.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()
}
