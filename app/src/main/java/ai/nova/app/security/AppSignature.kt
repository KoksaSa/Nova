package ai.nova.app.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Отпечаток ключа, которым подписана установленная Нова. Исходники открыты, и любой может собрать
 * похожее приложение с изменённым кодом (например, читающее коды из уведомлений). Единственный способ
 * убедиться, что стоит настоящая Нова, — сверить этот отпечаток с опубликованным в docs/SIGNING.md.
 */
object AppSignature {
    @Volatile
    private var checksum: String? = null

    /**
     * SHA-256 самого установленного APK — в отличие от отпечатка ключа он **свой у каждого релиза**.
     * Именно его публикует SHA256SUMS.txt в релизе: по нему видно, что APK не подменили по дороге,
     * даже если ключ подписи тот же (ключ обязан быть один, иначе Android не поставит обновление).
     */
    suspend fun checksum(context: Context): String? {
        checksum?.let { return it }
        val value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val apk = java.io.File(context.applicationInfo.sourceDir)
                val digest = MessageDigest.getInstance("SHA-256")
                apk.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }
        if (value != null) checksum = value
        return value
    }

    /** SHA-256 текущего сертификата подписи в виде «AB:CD:…»; null — не удалось прочитать. */
    fun fingerprint(context: Context): String? = runCatching {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val cert = signatures?.firstOrNull()?.toByteArray() ?: return null
        MessageDigest.getInstance("SHA-256").digest(cert).joinToString(":") { "%02X".format(it) }
    }.getOrNull()
}
