package ai.nova.core.web

import ai.nova.core.skills.BROWSER_USER_AGENT
import ai.nova.core.skills.fetchText
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException

/**
 * Загрузка страницы по проверенному адресу.
 *
 * Адрес проверяется ещё раз перед запросом: содержимое интернета — недоверенные данные, и страница
 * не должна иметь возможности заставить приложение сходить во внутреннюю сеть.
 */
class WebPageFetcher(private val http: HttpClient) {

    /** HTML страницы или null: недоступна, не тот тип или адрес не прошёл проверку. */
    suspend fun html(url: String): String? {
        if (!UrlGuard.allowed(url)) {
            Logger.i(TAG, "адрес отклонён проверкой")
            return null
        }
        return try {
            http.fetchText(url, BROWSER_USER_AGENT)
                .takeIf { it.contains('<') }
                ?.take(MAX_HTML)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "страница не открылась: ${e.message}")
            null
        }
    }

    private companion object {
        const val TAG = "WebPage"
        /** Разбору хватает первых сотен килобайт: остальное — скрипты и меню. */
        const val MAX_HTML = 400_000
    }
}
