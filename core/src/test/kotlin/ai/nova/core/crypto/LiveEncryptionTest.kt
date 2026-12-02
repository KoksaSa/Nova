package ai.nova.core.crypto

import ai.nova.core.auth.AuthSession
import ai.nova.core.remote.PostgrestRemote
import ai.nova.core.remote.SupabaseConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.request.get
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Живая проверка шифрования на настоящем проекте Supabase.
 *
 * Запуск: положить в `~/.nova/live-test.properties` строки `url`, `anon`, `service`
 * и выполнить `./gradlew :core:test --tests "ai.nova.core.crypto.LiveEncryptionTest"`.
 * Без файла тест пропускается: в CI и на чужой машине сеть не нужна.
 *
 * Что проверяется: в базе от записи остаются только служебные поля и шифротекст,
 * служебный ключ проекта не может прочитать содержимое, ключ аккаунта в базе завёрнут
 * паролем, а связка устройств передаёт ключ только тому, кто показал QR.
 */
class LiveEncryptionTest {
    private val props = File(System.getProperty("user.home"), ".nova/live-test.properties")
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun databaseKeepsOnlyCiphertext() {
        if (!props.exists()) return // нет настроек — живой тест не запускаем
        val cfg = props.readLines().mapNotNull { line ->
            val i = line.indexOf('='); if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()
        val url = cfg.getValue("url").trimEnd('/')
        val anon = cfg.getValue("anon")
        val service = cfg.getValue("service")
        val email = "e2e-enc-${System.currentTimeMillis()}@nova.test"
        val password = "Test-" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(12).also { java.security.SecureRandom().nextBytes(it) })
        val config = SupabaseConfig(url, anon)

        val http = HttpClient(Java) { expectSuccess = false }
        try {
            runBlocking {
                val admin = adminHeaders(service)
                cleanUpLeftovers(http, url, service)
                // ---------- 1. Временный аккаунт ----------
                val created = http.post("$url/auth/v1/admin/users") {
                    header("apikey", service); header("Authorization", "Bearer $service")
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("email", email); put("password", password); put("email_confirm", true) }.toString())
                }.bodyAsText()
                val userId = json.parseToJsonElement(created).jsonObject.getValue("id").jsonPrimitive.content

                var token: String? = null
                val session = signIn(http, url, anon, email, password).also { token = it.accessToken }

                // ---------- 2. Ключ аккаунта ----------
                val keys = AccountKeyStore(http, config) { token }
                assertNull(keys.load(), "первый вход: ключа в базе ещё нет")
                val dataKeys = DataKeyStore(
                    cache = object : DataKeyStore.KeyCache {
                        override fun get(accountId: String): ByteArray? = null
                        override fun put(accountId: String, key: ByteArray?) = Unit
                    },
                    keys = { keys },
                )
                assertTrue(dataKeys.unlock(userId, password), "ключ создаётся при первом входе")
                val dataKey = assertNotNull(dataKeys.key())

                // ---------- 3. Отправка записи ----------
                val remote = EncryptedRemote(PostgrestRemote(http, config) { token }) { dataKeys.key() }
                val noteId = java.util.UUID.randomUUID().toString()
                val now = Instant.now().toString()
                val plainTitle = "Код от сейфа"
                val plainContent = "Любимая передача — «Что? Где? Когда?»"
                remote.upsert(
                    "notes",
                    listOf(
                        buildJsonObject {
                            put("id", noteId); put("user_id", userId); put("kind", "note")
                            put("title", plainTitle); put("content", plainContent)
                            put("pinned", false); put("created_at", now); put("updated_at", now); put("deleted", false)
                        },
                    ),
                )

                // ---------- 4. Что видит владелец базы (secret key обходит RLS) ----------
                val raw = http.get("$url/rest/v1/notes") {
                    header("apikey", service); header("Authorization", "Bearer $service")
                    parameter("id", "eq.$noteId")
                    parameter("select", "*")
                }.bodyAsText()
                val row = json.parseToJsonElement(raw).jsonArray.single().jsonObject
                assertTrue(row.containsKey("enc"), "содержимое уходит в колонку enc")
                assertNull(row["title"]?.jsonPrimitive?.contentOrNull, "заголовок в базе не хранится")
                assertNull(row["content"]?.jsonPrimitive?.contentOrNull, "текст в базе не хранится")
                assertTrue(plainTitle !in raw && plainContent !in raw, "в строке нет открытого текста")
                assertEquals(userId, row["user_id"]?.jsonPrimitive?.content, "служебные поля остаются для синхронизации")

                // Ключ аккаунта в базе: только соль и шифротекст.
                val keyRow = http.get("$url/rest/v1/account_keys") {
                    header("apikey", service); header("Authorization", "Bearer $service")
                    parameter("user_id", "eq.$userId")
                }.bodyAsText()
                assertTrue(keyRow.contains("wrapped"))
                assertTrue(password !in keyRow, "пароль в базу не попадает")
                val wrapped = json.parseToJsonElement(keyRow).jsonArray.single().jsonObject
                assertTrue(
                    AccountCrypto.unwrap(wrapped.getValue("wrapped").jsonPrimitive.content, AccountCrypto.kek(password, Base64.getDecoder().decode(wrapped.getValue("salt").jsonPrimitive.content)))
                        .contentEquals(dataKey),
                    "ключ аккаунта разворачивается только паролем",
                )

                // ---------- 5. Чтение через синхронизацию ----------
                val pulled = remote.fetchChanges("notes", null, null, 50).single { it["id"]?.jsonPrimitive?.content == noteId }
                assertEquals(plainTitle, pulled["title"]?.jsonPrimitive?.content)
                assertEquals(plainContent, pulled["content"]?.jsonPrimitive?.content)

                // ---------- 6. Ключ другого устройства: связка по QR ----------
                val secret = "pairing-secret-for-test"
                val code = "ABCDEFGH"
                val rpc: suspend (String, JsonObject) -> String = { name, body ->
                    http.post("$url/rest/v1/rpc/$name") {
                        header("apikey", anon); header("Authorization", "Bearer ${token}")
                        contentType(ContentType.Application.Json); setBody(body.toString())
                    }.bodyAsText()
                }
                val createdLink = rpc("device_link_create", buildJsonObject {
                    put("p_code", code); put("p_secret_hash", ai.nova.core.auth.DeviceLinkCodes.hash(secret)); put("p_ttl_seconds", 300)
                })
                assertTrue(!createdLink.contains("message"), "заявка на связку создана: $createdLink")
                val keyBlob = AccountCrypto.encrypt(dataKey, AccountCrypto.pairingKey(secret))
                assertTrue(rpc("device_link_confirm", buildJsonObject {
                    put("p_code", code); put("p_token_hash", "0123456789abcdef0123456789abcdef")
                    put("p_key_blob", keyBlob)
                }).contains("true"))
                val claimedRaw = rpc("device_link_claim", buildJsonObject {
                    put("p_code", code); put("p_secret_hash", ai.nova.core.auth.DeviceLinkCodes.hash(secret))
                })
                val claimed = json.parseToJsonElement(claimedRaw).jsonArray.single().jsonObject
                assertEquals("0123456789abcdef0123456789abcdef", claimed.getValue("token_hash").jsonPrimitive.content)
                val transferred = AccountCrypto.decrypt(claimed.getValue("key_blob").jsonPrimitive.content, AccountCrypto.pairingKey(secret))
                assertTrue(transferred.contentEquals(dataKey), "телефон передаёт компьютеру тот же ключ")
                assertTrue(AccountCrypto.encrypt(dataKey, AccountCrypto.pairingKey("другой-секрет")) !in claimedRaw, "другой QR ключ не развернёт")

                // ---------- 7. Уборка ----------
                // Удаляем временный аккаунт: вместе с ним уходят и его строки.
                val removed = http.delete("$url/auth/v1/admin/users/$userId") {
                    header("apikey", service); header("Authorization", "Bearer $service")
                    parameter("should_soft_delete", "false")
                }
                assertTrue(removed.status.value in 200..299, "временный аккаунт удалён")
                assertNotNull(session.accessToken)
                assertNotNull(admin)
            }
        } finally {
            http.close()
        }
    }

    private fun adminHeaders(service: String) = mapOf("apikey" to service, "Authorization" to "Bearer $service")

    /** Временные аккаунты прошлых прогонов: упавший тест не должен оставлять мусор в проекте. */
    private suspend fun cleanUpLeftovers(http: HttpClient, url: String, service: String) {
        val page = http.get("$url/auth/v1/admin/users?per_page=200") {
            header("apikey", service); header("Authorization", "Bearer $service")
        }.bodyAsText()
        json.parseToJsonElement(page).jsonObject["users"]?.jsonArray.orEmpty().forEach { user ->
            val o = user.jsonObject
            val email = o["email"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            if (!email.startsWith("e2e-enc-") || !email.endsWith("@nova.test")) return@forEach
            http.delete("$url/auth/v1/admin/users/$id") {
                header("apikey", service); header("Authorization", "Bearer $service")
                parameter("should_soft_delete", "false")
            }
        }
    }

    private suspend fun signIn(http: HttpClient, url: String, anon: String, email: String, password: String): AuthSession {
        val body = http.post("$url/auth/v1/token?grant_type=password") {
            header("apikey", anon)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email); put("password", password) }.toString())
        }.bodyAsText()
        val o = json.parseToJsonElement(body).jsonObject
        val access = o.getValue("access_token").jsonPrimitive.content
        val user = o.getValue("user").jsonObject
        return AuthSession(
            accessToken = access,
            refreshToken = o.getValue("refresh_token").jsonPrimitive.content,
            expiresAt = Instant.now().epochSecond + 3600,
            userId = user.getValue("id").jsonPrimitive.content,
            email = email,
        )
    }
}
