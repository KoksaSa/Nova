package ai.nova.core.auth

import ai.nova.core.data.NovaJson
import ai.nova.core.remote.SupabaseConfig
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64

/**
 * Заявка на связку устройств. Код уезжает в QR на экране компьютера, секрет остаётся на компьютере:
 * по нему он и только он сможет забрать выданный телефоном вход.
 */
data class DevicePairing(val code: String, val secret: String, val expiresAt: Instant, val ttlSeconds: Int = 300) {
    /**
     * Что зашифровано в QR: код и одноразовый секрет. Секрет нужен телефону, чтобы передать
     * компьютеру ключ шифрования данных: ключ заворачивается в ключ, выведенный из этого секрета.
     */
    val qrText: String get() = DeviceLinkCodes.qrText(code, secret)
}

/** Код и секрет связки: короткий код человек может набрать руками, секрет — только из памяти процесса. */
object DeviceLinkCodes {
    /** Без похожих символов (0/O, 1/I/L), чтобы код можно было продиктовать и набрать. */
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val LENGTH = 8
    private const val PREFIX = "nova://link/"

    fun qrText(code: String, secret: String? = null) =
        PREFIX + code + if (secret.isNullOrBlank()) "" else "#" + secret

    fun newCode(random: SecureRandom = SecureRandom()): String =
        buildString(LENGTH) { repeat(LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    fun newSecret(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24).also { random.nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Хеш секрета: в базе не должно быть самого секрета. */
    fun hash(secret: String): String =
        MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** Код из QR или из ручного ввода: без пробелов и дефисов, заглавными. null — не похоже на код. */
    fun normalize(input: String): String? = parseQr(input)?.first ?: run {
        val s = input.trim().uppercase().filter { it.isLetterOrDigit() }
        s.takeIf { it.length == LENGTH && it.all { ch -> ch in ALPHABET } }
    }

    /**
     * Разбирает строку QR: код и, если он есть, одноразовый секрет компьютера.
     * Без секрета (код набрали руками) связка работает, но ключ шифрования придётся ввести паролем.
     */
    fun parseQr(input: String): Pair<String, String?>? {
        var s = input.trim()
        if (s.startsWith(PREFIX, ignoreCase = true)) s = s.substring(PREFIX.length)
        val hash = s.indexOf('#')
        val codePart = if (hash >= 0) s.substring(0, hash) else s
        val secret = if (hash >= 0) s.substring(hash + 1).trim().takeIf { it.isNotEmpty() } else null
        val code = codePart.uppercase().filter { it.isLetterOrDigit() }
        if (code.length != LENGTH || code.any { it !in ALPHABET }) return null
        return code to secret
    }

    /** Код для человека: ABCD-EFGH. */
    fun human(code: String) = if (code.length == LENGTH) code.take(4) + "-" + code.drop(4) else code
}

/**
 * Связка устройств по QR.
 *
 * 1. Компьютер (ещё без входа) создаёт заявку — [create].
 * 2. Телефон под своим аккаунтом сканирует QR и подтверждает код — [confirm].
 * 3. Компьютер забирает одноразовый вход и меняет его на свою сессию — [claim].
 *
 * Сессия у компьютера своя: телефон не передаёт свои токены и не выходит из аккаунта.
 */
class DeviceLinkClient(private val http: HttpClient, private val config: SupabaseConfig) {

    /** Создать заявку. Возвращает её вместе с временем истечения (сервер считает сам). */
    suspend fun create(ttlSeconds: Int = 300): DevicePairing {
        val secret = DeviceLinkCodes.newSecret()
        val code = DeviceLinkCodes.newCode()
        val json = rpc(
            "device_link_create",
            buildJsonObject {
                put("p_code", code)
                put("p_secret_hash", DeviceLinkCodes.hash(secret))
                put("p_ttl_seconds", ttlSeconds)
            },
            token = null,
        )
        // PostgREST отдаёт timestamptz строкой; на всякий случай понимаем и со смещением, и с Z.
        val expires = json.primitiveText()?.let { raw ->
            runCatching { Instant.parse(raw) }.getOrNull() ?: runCatching { java.time.OffsetDateTime.parse(raw).toInstant() }.getOrNull()
        }
        val ttl = expires?.let { Duration.between(Instant.now(), it).seconds.toInt().coerceIn(30, ttlSeconds) } ?: ttlSeconds
        return DevicePairing(code, secret, Instant.now().plusSeconds(ttl.toLong()), ttl)
    }

    /** Забрать выданный телефоном вход и ключ шифрования. null — телефон ещё не подтвердил код. */
    suspend fun claim(pairing: DevicePairing): Claimed? {
        val json = rpc(
            "device_link_claim",
            buildJsonObject {
                put("p_code", pairing.code)
                put("p_secret_hash", DeviceLinkCodes.hash(pairing.secret))
            },
            token = null,
        )
        val row = (json as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val tokenHash = row["token_hash"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return Claimed(verify(tokenHash), row["key_blob"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() })
    }

    /** Что телефон выдал компьютеру: своя сессия и (если телефон смог) завёрнутый ключ данных. */
    data class Claimed(val session: AuthSession, val keyBlob: String?)

    /**
     * Телефон подтверждает код компьютера. [accessToken] — сессия телефона,
     * [keyBlob] — ключ шифрования данных, завёрнутый в секрет из QR (см. [DevicePairing.qrText]).
     */
    suspend fun confirm(code: String, accessToken: String, keyBlob: String? = null) {
        if (!config.isConfigured) throw AuthException.NotConfigured()
        val response = try {
            http.post("${config.url}/functions/v1/device-link") {
                header("apikey", config.anonKey)
                header("Authorization", "Bearer $accessToken")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("code", code)
                        if (!keyBlob.isNullOrBlank()) put("keyBlob", keyBlob)
                    }.toString(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw AuthException.Network()
        } catch (e: Exception) {
            throw AuthException.Network()
        }
        val text = response.bodyAsText()
        if (response.status.value in 200..299) return
        Logger.w(TAG, "Связка не подтвердилась: ${response.status.value} ${text.take(200)}")
        if (response.status.value == 404) throw AuthException.LinkExpired()
        throw AuthException.Server("${response.status.value}${if (text.isBlank()) "" else ": ${text.take(160)}"}")
    }

    /** Одноразовый вход → своя сессия компьютера. */
    private suspend fun verify(tokenHash: String): AuthSession {
        val response = try {
            http.post("${config.url}/auth/v1/verify") {
                header("apikey", config.anonKey)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("type", "magiclink"); put("token_hash", tokenHash) }.toString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw AuthException.Network()
        } catch (e: Exception) {
            throw AuthException.Network()
        }
        val text = response.bodyAsText()
        if (response.status.value !in 200..299) {
            Logger.w(TAG, "Вход по связке не удался: ${response.status.value} ${text.take(200)}")
            // Одноразовый вход уже использован или просрочен — на компьютере нужно обновить QR.
            throw AuthException.LinkExpired()
        }
        val json = runCatching { NovaJson.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw AuthException.Server("пустой ответ входа")
        return authSession(json)
    }

    private suspend fun rpc(function: String, body: JsonObject, token: String?): kotlinx.serialization.json.JsonElement {
        if (!config.isConfigured) throw AuthException.NotConfigured()
        val response: HttpResponse = try {
            http.post("${config.url}/rest/v1/rpc/$function") {
                header("apikey", config.anonKey)
                header("Authorization", "Bearer ${token ?: config.anonKey}")
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw AuthException.Network()
        } catch (e: Exception) {
            throw AuthException.Network()
        }
        val text = response.bodyAsText()
        if (response.status.value in 200..299) {
            return runCatching { NovaJson.parseToJsonElement(text) }.getOrDefault(JsonNull)
        }
        // Функций нет в проекте (не применена схема) — это не «нет сети», а понятная ошибка настройки.
        if (response.status.value == 404) throw AuthException.Server("связка устройств не настроена на сервере")
        Logger.w(TAG, "$function: ${response.status.value} ${text.take(200)}")
        throw AuthException.Server("${response.status.value}${if (text.isBlank()) "" else ": ${text.take(160)}"}")
    }

    private fun kotlinx.serialization.json.JsonElement.primitiveText(): String? = (this as? JsonPrimitive)?.contentOrNull

    companion object { private const val TAG = "DeviceLink" }
}
