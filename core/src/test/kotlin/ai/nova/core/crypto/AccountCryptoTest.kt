package ai.nova.core.crypto

import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.remote.SupabaseConfig
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AccountCryptoTest {

    private fun row(vararg pairs: Pair<String, String>) = buildJsonObject {
        pairs.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
    }

    @Test
    fun `ключ данных разворачивается паролем и не разворачивается другим`() {
        val data = AccountCrypto.newDataKey()
        val salt = AccountCrypto.newSalt()
        val wrapped = AccountCrypto.wrap(data, AccountCrypto.kek("правильный пароль", salt))

        assertContentEquals(data, AccountCrypto.unwrap(wrapped, AccountCrypto.kek("правильный пароль", salt)))
        assertFailsWith(AccountCrypto.WrongPassword::class) {
            AccountCrypto.unwrap(wrapped, AccountCrypto.kek("другой пароль", salt))
        }
    }

    @Test
    fun `параметры вывода ключа читаются из строки kdf`() {
        assertEquals(150_000, AccountCrypto.iterationsOf(AccountCrypto.KDF))
        assertEquals(210_000, AccountCrypto.iterationsOf("pbkdf2-sha256-210000"))
        assertEquals(150_000, AccountCrypto.iterationsOf("неизвестно"))
    }

    @Test
    fun `ключ для связки зависит от секрета компьютера`() {
        val data = AccountCrypto.newDataKey()
        val blob = AccountCrypto.encrypt(data, AccountCrypto.pairingKey("секрет-компьютера"))

        assertContentEquals(data, AccountCrypto.decrypt(blob, AccountCrypto.pairingKey("секрет-компьютера")))
        assertFailsWith<Exception> { AccountCrypto.decrypt(blob, AccountCrypto.pairingKey("другой-секрет")) }
    }

    @Test
    fun `в базу уходит только шифротекст, обратно возвращается та же запись`() {
        runBlocking {
        val fake = CapturingRemote()
        val key = AccountCrypto.newDataKey()
        val remote = EncryptedRemote(fake) { key }

        val note = row(
            "id" to "n-1", "kind" to "note", "title" to "Купить хлеб", "content" to "и молоко",
            "created_at" to "2026-12-02T09:00:00Z", "updated_at" to "2026-12-02T09:00:00Z", "deleted" to "false",
        )
        remote.upsert("notes", listOf(note))

        val sent = fake.sent.single()
        assertEquals("n-1", sent["id"]?.jsonPrimitive?.contentOrNull)
        assertNotNull(sent["enc"]?.jsonPrimitive?.contentOrNull, "шифротекст обязателен")
        // Ни названия, ни текста в отправленной строке быть не должно.
        assertEquals("null", sent["title"].toString())
        assertEquals("null", sent["content"].toString())

        fake.incoming = listOf(sent)
        val received = remote.fetchChanges("notes", null, null, 10).single()
        assertEquals("Купить хлеб", received["title"]?.jsonPrimitive?.contentOrNull)
        assertEquals("и молоко", received["content"]?.jsonPrimitive?.contentOrNull)
        assertEquals("note", received["kind"]?.jsonPrimitive?.contentOrNull)
        }
    }

    @Test
    fun `без ключа отправка запрещена`() {
        runBlocking {
        val remote = EncryptedRemote(CapturingRemote()) { null }
        assertFailsWith<EncryptedRemote.Locked> {
            remote.upsert("notes", listOf(row("id" to "x", "title" to "т")))
        }
        }
    }

    @Test
    fun `старые строки без шифрования читаются как есть`() {
        runBlocking {
        val legacy = row("id" to "old", "title" to "Открытая запись", "updated_at" to "2026-01-01T00:00:00Z")
        val remote = EncryptedRemote(CapturingRemote().apply { incoming = listOf(legacy) }) { null }
        val got = remote.fetchChanges("notes", null, null, 10).single()
        assertEquals("Открытая запись", got["title"]?.jsonPrimitive?.contentOrNull)
        }
    }

    @Test
    fun `строки с чужим ключом пропускаются, а не приходят пустыми`() {
        runBlocking {
        val key = AccountCrypto.newDataKey()
        val captor = CapturingRemote()
        EncryptedRemote(captor) { key }.upsert("notes", listOf(row("id" to "n-1", "title" to "Моя запись")))
        val mine = captor.sent.single()
        val captor2 = CapturingRemote()
        EncryptedRemote(captor2) { AccountCrypto.newDataKey() }.upsert("notes", listOf(row("id" to "n-2", "title" to "Чужая")))
        val foreign = captor2.sent.single()

        val remote = EncryptedRemote(CapturingRemote().apply { incoming = listOf(foreign, mine) }) { key }
        val got = remote.fetchChanges("notes", null, null, 10)
        assertEquals(1, got.size, "нечитаемая строка не должна попасть в синхронизацию")
        assertEquals("n-1", got.single()["id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Моя запись", got.single()["title"]?.jsonPrimitive?.contentOrNull)
        assertEquals(1, remote.skipped)
        }
    }

    @Test
    fun `ключ аккаунта сохраняется на устройстве и восстанавливается при запуске`() {
        val cache = MemoryCache()
        val key = AccountCrypto.newDataKey()
        DataKeyStore(cache) { NoKeyStore() }.adopt("user-1", key)
        cache.assertStored("user-1", key)

        val restored = DataKeyStore(cache) { NoKeyStore() }
        assertTrue(restored.restore("user-1"))
        assertContentEquals(key, restored.key())

        val stranger = DataKeyStore(cache) { NoKeyStore() }
        assertTrue(!stranger.restore("user-2"))
        assertEquals(null, stranger.key())
    }

    private class MemoryCache : DataKeyStore.KeyCache {
        private val map = HashMap<String, ByteArray>()

        override fun get(accountId: String): ByteArray? = map[accountId]

        override fun put(accountId: String, key: ByteArray?) {
            if (key == null) map.remove(accountId) else map[accountId] = key
        }

        fun assertStored(accountId: String, key: ByteArray) = assertContentEquals(key, map[accountId])
    }

    /** Тесты восстановления ключа в базу не ходят: клиент создаётся лениво и не используется. */
    private class NoKeyStore : AccountKeyStore(
        HttpClient(),
        SupabaseConfig("https://example.supabase.co", "key"),
        { null },
    )

    private class CapturingRemote : RemoteDataSource {
        var sent: List<JsonObject> = emptyList()
        var incoming: List<JsonObject> = emptyList()

        override suspend fun upsert(table: String, rows: List<JsonObject>) {
            sent = rows
        }

        override suspend fun fetchChanges(table: String, since: Instant?, afterId: String?, limit: Int) = incoming

        override suspend fun fetchSingle(table: String): JsonObject? = incoming.firstOrNull()
    }
}
