package ai.nova.core.crypto

import ai.nova.core.auth.AuthException
import ai.nova.core.data.NovaJson
import ai.nova.core.remote.RemoteException
import ai.nova.core.remote.SupabaseConfig
import ai.nova.core.util.Redactor
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.util.Base64

/** Завёрнутый ключ аккаунта, как он лежит в базе. */
data class WrappedKey(val salt: String, val wrapped: String, val kdf: String)

/**
 * Ключ аккаунта в базе: соль и ключ данных, завёрнутый паролем.
 * Сам пароль и развёрнутый ключ на сервер не попадают.
 */
open class AccountKeyStore(
    private val http: HttpClient,
    private val config: SupabaseConfig,
    private val token: suspend (forceRefresh: Boolean) -> String?,
) {
    suspend fun load(): WrappedKey? {
        val text = request { t ->
            http.get("${config.url}/rest/v1/account_keys") {
                header("apikey", config.anonKey)
                header("Authorization", "Bearer $t")
                parameter("select", "salt,wrapped,kdf")
                parameter("limit", 1)
            }
        }
        val row = NovaJson.parseToJsonElement(text).jsonArray.firstOrNull()?.jsonObject ?: return null
        val salt = row["salt"]?.jsonPrimitive?.content ?: return null
        val wrapped = row["wrapped"]?.jsonPrimitive?.content ?: return null
        val kdf = row["kdf"]?.jsonPrimitive?.content ?: AccountCrypto.KDF
        return WrappedKey(salt, wrapped, kdf)
    }

    /** Первое устройство создаёт ключ; повторная запись перезаписывает его (например, при смене пароля). */
    suspend fun save(key: WrappedKey) {
        val body = buildJsonObject {
            put("salt", JsonPrimitive(key.salt))
            put("wrapped", JsonPrimitive(key.wrapped))
            put("kdf", JsonPrimitive(key.kdf))
            put("updated_at", JsonPrimitive(java.time.Instant.now().toString()))
        }
        request { t ->
            http.post("${config.url}/rest/v1/account_keys") {
                header("apikey", config.anonKey)
                header("Authorization", "Bearer $t")
                parameter("on_conflict", "user_id")
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(JsonArray(listOf(body)).toString())
            }
        }
    }

    private suspend fun request(block: suspend (String) -> io.ktor.client.statement.HttpResponse): String {
        val t = token(false) ?: throw AuthException.SessionExpired()
        val response = try {
            block(t)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw RemoteException.Offline()
        }
        val text = response.bodyAsText()
        return when (response.status.value) {
            in 200..299 -> text
            401 -> throw AuthException.SessionExpired()
            else -> throw RemoteException.Http(response.status.value, Redactor.redact(text).take(300))
        }
    }
}

/**
 * Ключ данных аккаунта в памяти и в защищённом хранилище устройства.
 *
 * Запоминать пароль не нужно: при входе с паролем ключ разворачивается один раз и кладётся
 * в хранилище секретов (Android Keystore / DPAPI). Если хранилище пусто — ключ можно получить
 * паролем или вместе со связкой с телефона.
 */
class DataKeyStore(
    private val cache: KeyCache,
    /** Клиент account_keys; создаётся лениво — пока ключ взят из хранилища устройства, сеть не нужна. */
    private val keys: () -> AccountKeyStore,
) {
    @Volatile
    private var current: ByteArray? = null

    @Volatile
    private var userId: String? = null

    /** Ключ для шифрования строк; null — аккаунт ещё не разблокирован. */
    fun key(): ByteArray? = current

    val unlocked: Boolean get() = current != null

    /** Подхватить ключ, сохранённый на этом устройстве в прошлый раз. */
    fun restore(accountId: String): Boolean {
        userId = accountId
        current = cache.get(accountId)
        return current != null
    }

    /** Ключ уже есть (например, пришёл со связкой с телефона) — просто сохраняем. */
    fun adopt(accountId: String, dataKey: ByteArray) {
        userId = accountId
        current = dataKey
        cache.put(accountId, dataKey)
    }

    /**
     * Разворачивает ключ паролем, а если ключа в базе ещё нет — создаёт новый.
     * Так первый вход на новом устройстве всегда даёт рабочий аккаунт.
     *
     * @return true, если ключ создан впервые: данные аккаунта ещё лежат в базе открытым текстом
     *   и их нужно отправить заново — уже зашифрованными.
     */
    suspend fun unlock(accountId: String, password: String): Boolean {
        userId = accountId
        val store = keys()
        val stored = store.load()
        val created = stored == null
        val dataKey = if (stored == null) {
            val data = AccountCrypto.newDataKey()
            val salt = AccountCrypto.newSalt()
            store.save(WrappedKey(Base64.getEncoder().encodeToString(salt), AccountCrypto.wrap(data, AccountCrypto.kek(password, salt)), AccountCrypto.KDF))
            data
        } else {
            AccountCrypto.unwrap(stored.wrapped, AccountCrypto.kek(password, Base64.getDecoder().decode(stored.salt), stored.kdf))
        }
        adopt(accountId, dataKey)
        return created
    }

    fun forget() {
        userId?.let { cache.put(it, null) }
        current = null
        userId = null
    }

    /** Защищённое хранилище устройства (Android Keystore, DPAPI на Windows). */
    interface KeyCache {
        fun get(accountId: String): ByteArray?
        fun put(accountId: String, key: ByteArray?)
    }
}
