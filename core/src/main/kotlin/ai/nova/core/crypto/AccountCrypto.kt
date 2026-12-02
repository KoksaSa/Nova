package ai.nova.core.crypto

import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.util.Logger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Шифрование данных аккаунта на устройстве (E2E).
 *
 * Ключ данных аккаунта (32 случайных байта) не покидает устройство в открытом виде: в базе лежит
 * он же, завёрнутый ключом из пароля пользователя (PBKDF2 → AES-GCM). Поэтому владелец проекта
 * Supabase и администратор базы видят в таблицах только шифротекст — прочитать записи им нечем.
 */
object AccountCrypto {

    /** Параметры вывода ключа из пароля: строка хранится в account_keys.kdf. */
    const val KDF = "pbkdf2-sha256-150000"
    private const val DEFAULT_ITERATIONS = 150_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val SALT_BYTES = 16
    private const val DATA_KEY_BYTES = 32
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val PBKDF2 = "PBKDF2WithHmacSHA256"
    private const val PAIRING_INFO = "nova-device-link-v1"

    /** Пароль не подошёл: ключ данных не разворачивается. */
    class WrongPassword : Exception("Не удалось расшифровать данные: неверный пароль")

    fun newDataKey(): ByteArray = ByteArray(DATA_KEY_BYTES).also { SecureRandom().nextBytes(it) }

    fun newSalt(): ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }

    /** Ключ шифрования из пароля (KEK). Пароль нигде не сохраняется. */
    fun kek(password: String, salt: ByteArray, kdf: String = KDF): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterationsOf(kdf), KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun iterationsOf(kdf: String): Int =
        kdf.substringAfterLast('-').toIntOrNull()?.takeIf { it in 10_000..1_000_000 } ?: DEFAULT_ITERATIONS

    /** Заворачивает ключ данных ключом из пароля — эта строка и уходит в account_keys.wrapped. */
    fun wrap(dataKey: ByteArray, kek: ByteArray): String = encrypt(dataKey, kek)

    fun unwrap(wrapped: String, kek: ByteArray): ByteArray =
        try {
            decrypt(wrapped, kek)
        } catch (e: Exception) {
            throw WrongPassword()
        }

    /** Ключ для передачи при связке устройств: HKDF-SHA256 от секрета, который знает только компьютер. */
    fun pairingKey(pairingSecret: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pairingSecret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(PAIRING_INFO.toByteArray(Charsets.UTF_8))
    }

    /** AES-256-GCM: результат — base64(IV ‖ шифротекст ‖ тег). */
    fun encrypt(plain: ByteArray, key: ByteArray): String {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain))
    }

    fun decrypt(blob: String, key: ByteArray): ByteArray {
        val bytes = Base64.getDecoder().decode(blob)
        require(bytes.size > IV_BYTES) { "Слишком короткий шифротекст" }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, bytes.copyOfRange(0, IV_BYTES)),
        )
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }
}

/**
 * Шифрование строк синхронизации: в базу уезжает только колонка `enc`, а служебные поля
 * (id, владелец, метки времени, признак удаления) остаются как есть — по ним работают
 * синхронизация, last-write-wins и правила доступа.
 *
 * Внутри приложения строки остаются обычными: декоратор шифрует их на отправку и расшифровывает
 * при получении, поэтому движок синхронизации и репозитории о шифровании не знают.
 */
class EncryptedRemote(
    private val inner: RemoteDataSource,
    /** Ключ данных аккаунта; null — ключа ещё нет (нужен пароль), отправлять данные нельзя. */
    private val key: () -> ByteArray?,
) : RemoteDataSource {

    /** Без ключа отправлять нельзя: данные ушли бы открытым текстом. */
    class Locked : Exception("Нужен пароль, чтобы расшифровать данные аккаунта.")

    /**
     * Сколько строк не удалось прочитать в последней странице: они зашифрованы другим ключом
     * (например, остались от потерянной копии ключа). Такие строки пропускаем, а не сливаем
     * с локальными — иначе пустая оболочка затёрла бы данные на этом устройстве.
     */
    @Volatile
    var skipped: Int = 0
        private set

    override suspend fun upsert(table: String, rows: List<JsonObject>) {
        val k = key() ?: throw Locked()
        inner.upsert(table, rows.map { encryptRow(it, k) })
    }

    override suspend fun fetchChanges(table: String, since: Instant?, afterId: String?, limit: Int): List<JsonObject> {
        val rows = inner.fetchChanges(table, since, afterId, limit)
        skipped = 0
        val readable = rows.mapNotNull { decryptRow(it) }
        if (skipped > 0) Logger.w(TAG, "$table: пропущено строк с чужим ключом — $skipped")
        return readable
    }

    override suspend fun fetchSingle(table: String): JsonObject? = inner.fetchSingle(table)?.let { decryptRow(it) }

    /** null — строку прочитать нечем: пропускаем её, а не превращаем в пустую запись. */
    private fun decryptRow(row: JsonObject): JsonObject? {
        val blob = (row["enc"] as? JsonPrimitive)?.contentOrNull ?: return row
        val k = key() ?: throw Locked()
        val data = runCatching { Rows.parse(AccountCrypto.decrypt(blob, k)) }.getOrElse {
            skipped++
            return null
        }
        return JsonObject(row.filterKeys { it in META } + data)
    }

    private fun encryptRow(row: JsonObject, k: ByteArray): JsonObject {
        val data = row.filterKeys { it !in META }
        if (data.isEmpty()) return row
        val blob = AccountCrypto.encrypt(Rows.encode(data), k)
        // Колонки с данными обнуляем: открытое значение не должно остаться в строке.
        val cleared = data.keys.associateWith<_, JsonElement> { JsonNull }
        return JsonObject(row.filterKeys { it in META } + cleared + mapOf("enc" to JsonPrimitive(blob)))
    }

    private companion object {
        const val TAG = "EncryptedRemote"

        /** Поля, которые нужны серверу: доступ, порядок синхронизации и мягкое удаление. */
        val META = setOf("id", "user_id", "created_at", "updated_at", "deleted", "server_updated_at")
    }
}

/** JSON внутри шифротекста. */
internal object Rows {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(data: Map<String, JsonElement>): ByteArray =
        JsonObject(data).toString().toByteArray(Charsets.UTF_8)

    fun parse(bytes: ByteArray): Map<String, JsonElement> =
        runCatching { json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject }
            .getOrElse { emptyMap() }
}
