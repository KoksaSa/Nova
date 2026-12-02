package ai.nova.core.auth

import ai.nova.core.qr.QrCodes
import ai.nova.core.remote.SupabaseConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Связка устройств по QR: код, секрет, подтверждение телефоном и обмен одноразового входа на сессию. */
class DeviceLinkTest {
    private val config = SupabaseConfig("https://demo.supabase.co", "anon-key")
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private val session = """{"access_token":"tok","refresh_token":"ref","expires_at":99,"user":{"id":"uid-1","email":"a@b.c"}}"""

    @Test fun codeIsReadableAndNormalizes() {
        val code = DeviceLinkCodes.newCode()
        assertEquals(8, code.length)
        assertEquals(code, DeviceLinkCodes.normalize(DeviceLinkCodes.human(code).lowercase()))
        assertEquals(code, DeviceLinkCodes.normalize("nova://link/$code"))
        // Похожие символы не выдаются: код можно продиктовать.
        assertTrue(code.none { it in "01OIL" })
        assertNull(DeviceLinkCodes.normalize("ABC"))
        assertNull(DeviceLinkCodes.normalize("00000000"))
    }

    @Test fun secretIsNeverStoredOpenly() {
        val secret = DeviceLinkCodes.newSecret()
        val hash = DeviceLinkCodes.hash(secret)
        assertEquals(64, hash.length)
        assertTrue(secret !in hash)
        assertEquals(hash, DeviceLinkCodes.hash(secret), "хеш должен быть стабильным")
    }

    /**
     * QR — это одноразовый пропуск компьютера: в нём код и секрет, которым телефон заворачивает
     * ключ шифрования. Экран показывается только владельцу, а код живёт пять минут.
     */
    @Test fun qrCarriesCodeAndPairingSecret() {
        val pairing = DevicePairing("ABCDEFGH", "s3cret", java.time.Instant.now().plusSeconds(300))
        val qr = QrCodes.encode(pairing.qrText)
        val decoded = cameraSees(qr)
        assertEquals(pairing.qrText, decoded)
        assertEquals("ABCDEFGH" to "s3cret", DeviceLinkCodes.parseQr(decoded!!))
        assertEquals("ABCDEFGH", DeviceLinkCodes.normalize(decoded))
    }

    /** Код, набранный руками, работает без секрета — ключ тогда вводят паролем. */
    @Test fun manualCodeHasNoSecret() {
        assertEquals("ABCDEFGH" to null, DeviceLinkCodes.parseQr("ABCDEFGH"))
        assertEquals("ABCDEFGH" to null, DeviceLinkCodes.parseQr("nova://link/abcd-efgh"))
    }

    /** Кадр камеры: модули увеличены и окружены белым полем — так QR выглядит на экране. */
    private fun cameraSees(qr: ai.nova.core.qr.QrMatrix, scale: Int = 8, quiet: Int = 4): String? {
        val side = (qr.size + quiet * 2) * scale
        val pixels = IntArray(side * side) { 0xFFFFFFFF.toInt() }
        for (y in 0 until qr.size) for (x in 0 until qr.size) {
            if (!qr.isDark(x, y)) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                val px = (x + quiet) * scale + dx
                val py = (y + quiet) * scale + dy
                pixels[py * side + px] = 0xFF000000.toInt()
            }
        }
        return QrCodes.decode(pixels, side, side)
    }

    @Test fun createThenClaimReturnsOwnSession() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        var phase = 0
        val http = HttpClient(MockEngine { req ->
            requests += req
            when {
                req.url.encodedPath.endsWith("/device_link_create") ->
                    respond("\"2026-12-02T10:05:00+00:00\"", HttpStatusCode.OK, json)
                req.url.encodedPath.endsWith("/device_link_claim") -> when (phase) {
                    0 -> respond("[]", HttpStatusCode.OK, json)
                    else -> respond("""[{"token_hash":"th-1","email":"a@b.c"}]""", HttpStatusCode.OK, json)
                }
                req.url.encodedPath == "/auth/v1/verify" -> respond(session, HttpStatusCode.OK, json)
                else -> respond("{}", HttpStatusCode.NotFound, json)
            }
        })
        val client = DeviceLinkClient(http, config)
        val pairing = client.create()
        assertEquals(8, pairing.code.length)
        val create = requests.first()
        assertEquals("/rest/v1/rpc/device_link_create", create.url.encodedPath)
        assertEquals("anon-key", create.headers["apikey"])
        val body = (create.body as TextContent).text
        assertTrue(body.contains(DeviceLinkCodes.hash(pairing.secret)), "на сервер уходит только хеш секрета")
        assertTrue(pairing.secret !in body, "сам секрет на сервер не отправляется")

        assertNull(client.claim(pairing), "пока телефон не подтвердил — сессии нет")

        phase = 1
        val claimed = client.claim(pairing)
        assertNotNull(claimed)
        assertEquals("tok", claimed.session.accessToken)
        assertEquals("uid-1", claimed.session.userId)
        assertEquals("/auth/v1/verify", requests.last().url.encodedPath)
        assertTrue((requests.last().body as TextContent).text.contains("th-1"))
    }

    @Test fun expiredLinkIsReported() = runTest {
        val http = HttpClient(MockEngine { req ->
            when {
                req.url.encodedPath.endsWith("/device_link_claim") -> respond("""[{"token_hash":"used"}]""", HttpStatusCode.OK, json)
                else -> respond("""{"error":"invalid"}""", HttpStatusCode.Forbidden, json)
            }
        })
        val client = DeviceLinkClient(http, config)
        val pairing = DevicePairing("ABCDEFGH", DeviceLinkCodes.newSecret(), java.time.Instant.now().plusSeconds(60))
        assertFailsWith<AuthException.LinkExpired> { client.claim(pairing) }
    }

    @Test fun phoneConfirmSendsCodeWithItsOwnSession() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val http = HttpClient(MockEngine { req ->
            requests += req
            respond("""{"ok":true}""", HttpStatusCode.OK, json)
        })
        DeviceLinkClient(http, config).confirm("ABCDEFGH", "phone-token")
        val req = requests.single()
        assertEquals("/functions/v1/device-link", req.url.encodedPath)
        assertEquals("Bearer phone-token", req.headers[HttpHeaders.Authorization])
        assertTrue((req.body as TextContent).text.contains("ABCDEFGH"))
    }

    @Test fun missingServerFunctionIsExplained() = runTest {
        val http = HttpClient(MockEngine { respond("{}", HttpStatusCode.NotFound, json) })
        val client = DeviceLinkClient(http, config)
        assertFailsWith<AuthException.Server> { client.create() }
    }

    @Test fun managerAdoptsPairingSession() = runTest {
        val store = object : SessionStore {
            var value: AuthSession? = null
            override suspend fun load() = value
            override suspend fun save(session: AuthSession?) { value = session }
        }
        val manager = AuthManager({ null }, store, ai.nova.core.util.FixedTimeSource(java.time.Instant.parse("2026-12-02T09:00:00Z")))
        manager.adopt(AuthSession("tok", "ref", 99, "uid-9", "me@nova.ai"))
        assertIs<AuthState.SignedIn>(manager.state.value)
        assertEquals("uid-9", store.value?.userId)
    }
}
