package ai.nova.desktop

import ai.nova.core.remote.SupabaseConfig
import java.util.Properties

/**
 * Адрес и публичный ключ Supabase для клиента Windows.
 *
 * Значения записываются в ресурсы при сборке из тех же gradle-свойств, что у Android:
 * пользователю ничего настраивать не нужно — вход, синхронизация и связка с телефоном работают сразу.
 */
object DesktopSupabase {
    private val values: Properties = Properties().apply {
        runCatching {
            DesktopSupabase::class.java.getResourceAsStream("/ai/nova/desktop/supabase.properties")?.use { load(it) }
        }
    }

    val url: String = values.getProperty("url").orEmpty().trim().trimEnd('/')
    val key: String = values.getProperty("key").orEmpty().trim()

    fun config(): SupabaseConfig = SupabaseConfig(url, key)
}
