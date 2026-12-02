package ai.nova.desktop

import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Доверие сертификатам операционной системы, как у браузеров.
 *
 * JVM доверяет только своему файлу cacerts: в сети с корпоративным прокси (он расшифровывает HTTPS
 * своим корневым сертификатом, установленным в систему) вход в аккаунт и синхронизация падали
 * с «PKIX path building failed» — у пользователя это выглядело как «Нет связи с сервером».
 * Здесь к стандартным центрам сертификации добавляются системные (Windows-ROOT на Windows,
 * связки ключей на macOS). Если системное хранилище недоступно, остаётся обычная проверка JVM.
 */
internal object SystemCertificates {

    fun install() {
        val managers = buildList {
            defaultManagers()?.let(::add)
            systemManagers()?.let(::add)
        }
        if (managers.isEmpty()) return
        runCatching {
            SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<X509TrustManager>(Composite(managers)), SecureRandom())
            }
        }.onSuccess { SSLContext.setDefault(it) }
    }

    private fun defaultManagers(): X509TrustManager? = runCatching {
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
    }.getOrNull()

    private fun systemManagers(): X509TrustManager? {
        val os = System.getProperty("os.name").orEmpty()
        val store = runCatching {
            when {
                os.startsWith("Windows") -> KeyStore.getInstance("Windows-ROOT").apply { load(null, null) }
                os.startsWith("Mac") -> KeyStore.getInstance("KeychainStore").apply { load(null, null) }
                else -> return null
            }
        }.getOrNull() ?: return null
        return runCatching {
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(store) }
                .trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        }.getOrNull()
    }

    /** Проверяет сертификат по любому из хранилищ: системное дополняет стандартное, а не заменяет его. */
    private class Composite(private val delegates: List<X509TrustManager>) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = check(chain, authType, client = true)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = check(chain, authType, client = false)

        override fun getAcceptedIssuers(): Array<X509Certificate> = delegates.flatMap { it.acceptedIssuers.toList() }.toTypedArray()

        private fun check(chain: Array<X509Certificate>, authType: String, client: Boolean) {
            var failure: Throwable? = null
            for (delegate in delegates) {
                try {
                    if (client) delegate.checkClientTrusted(chain, authType) else delegate.checkServerTrusted(chain, authType)
                    return
                } catch (e: Throwable) {
                    failure = e
                }
            }
            throw failure ?: IllegalStateException("Нет доверенных сертификатов")
        }
    }
}
