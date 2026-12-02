package ai.nova.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import ai.nova.core.util.Logger
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Хранилище секретов (API-ключи, токены Supabase, пароль локальной БД).
 * Значения шифруются AES-256-GCM ключом, который создаётся и живёт в Android Keystore
 * (не извлекается из устройства). В SharedPreferences лежит только шифротекст.
 */
class KeystoreSecretStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun get(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val iv = bytes.copyOfRange(0, IV_SIZE)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
        } catch (e: Exception) {
            // Ключ Keystore мог быть утрачен (например, восстановление на другом устройстве) — секрет недоступен.
            Logger.w(TAG, "Не удалось расшифровать секрет «$key»", e)
            null
        }
    }

    @Synchronized
    fun put(key: String, value: String?) {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(key).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(key, Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
    }

    fun contains(key: String): Boolean = prefs.contains(key)

    /** Пароль для шифрования локальной БД (SQLCipher). Генерируется один раз. */
    /** Keystore не смог расшифровать сохранённый пароль БД — новый генерировать нельзя (иначе потеря данных). */
    class KeystoreUnavailableException : IllegalStateException("Android Keystore недоступен")

    @Synchronized
    fun databasePassphrase(): ByteArray {
        if (contains(DB_KEY)) {
            // Пароль уже есть: при временном сбое Keystore пробуем ещё раз, но НИКОГДА не перезаписываем его.
            repeat(3) { attempt ->
                get(DB_KEY)?.let { return it.toByteArray(Charsets.UTF_8) }
                if (attempt < 2) Thread.sleep(150)
            }
            throw KeystoreUnavailableException()
        }
        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hex = random.joinToString("") { "%02x".format(it) }
        put(DB_KEY, hex)
        return hex.toByteArray(Charsets.UTF_8)
    }

    fun hasDatabasePassphrase(): Boolean = contains(DB_KEY)

    /**
     * Откладывает (не удаляет) зашифрованный пароль БД под другим именем — вместе с переименованной БД
     * это позволяет позже восстановить данные, если сбой Keystore был временным.
     */
    @Synchronized
    fun moveDatabasePassphraseAside(suffix: String) {
        val raw = prefs.getString(DB_KEY, null) ?: return
        prefs.edit().putString("${DB_KEY}_backup_$suffix", raw).remove(DB_KEY).apply()
    }

    /** Пароль БД, отложенный вместе с копией файла (`nova.db.bak-<suffix>`). */
    @Synchronized
    fun databasePassphraseBackup(suffix: String): String? = get("${DB_KEY}_backup_$suffix")

    /** После успешного восстановления старых данных отложенный пароль снова становится основным. */
    @Synchronized
    fun promoteDatabasePassphrase(suffix: String) {
        val raw = prefs.getString("${DB_KEY}_backup_$suffix", null) ?: return
        prefs.edit().putString(DB_KEY, raw).apply()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "Secrets"
        private const val PREFS = "nova_secure_v1"
        private const val ALIAS = "nova_master_key_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
        private const val DB_KEY = "db_passphrase"

        fun aiKey(providerId: String) = "ai_key_$providerId"
        const val SESSION = "supabase_session"
        const val SUPABASE_ANON_OVERRIDE = "supabase_anon_key_override"
        /** Код доступа к веб-приложению Google Таблицы: без него скрипт не примет записи. */
        const val SHEETS_TOKEN = "sheets_token"
        /** Ключ шифрования данных аккаунта: в базе лежит только шифротекст, ключ — здесь. */
        fun dataKey(accountId: String) = "data_key_$accountId"
        /** Постоянный id этого устройства в списке устройств аккаунта. */
        const val DEVICE_ID = "sync_device_id"
    }
}
