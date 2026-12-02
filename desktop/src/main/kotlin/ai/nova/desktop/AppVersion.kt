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

    val current: String = fromResources()
        ?: System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() }
        ?: "dev"

    private fun fromResources(): String? = runCatching {
        AppVersion::class.java.getResourceAsStream(PATH)?.use { stream ->
            Properties().apply { load(stream) }.getProperty("version")?.trim()?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()
}
