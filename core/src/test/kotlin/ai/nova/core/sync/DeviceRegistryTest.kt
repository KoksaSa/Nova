package ai.nova.core.sync

import ai.nova.core.remote.RemoteDataSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceRegistryTest {

    private val phone = DeviceIdentity("phone-1", "Pixel 8", "android")
    private val pc = DeviceIdentity("pc-1", "DESKTOP-NOVA", "windows")
    private val at = Instant.parse("2026-12-02T09:00:00Z")

    @Test
    fun `время связи обновляется, а отвязка не снимается`() = runBlocking {
        val table = FakeTable()
        val registry = RemoteDeviceRegistry(table) { at }
        registry.touch(phone)
        registry.touch(pc)
        assertEquals(2, registry.list().size)

        registry.revoke(pc.id)
        assertTrue(registry.isRevoked(pc.id))
        assertFalse(registry.isRevoked(phone.id))

        // Компьютер продолжает отмечаться на связи — отвязка при этом не должна исчезнуть.
        registry.touch(pc)
        assertTrue(registry.isRevoked(pc.id), "отметка о связи не снимает отвязку")
    }

    @Test
    fun `отметка о связи и отвязка не переписывают чужие поля`() = runBlocking {
        val table = FakeTable()
        val registry = RemoteDeviceRegistry(table) { at }
        registry.revoke(pc.id)
        assertEquals(setOf("id", "revoked", "updated_at"), table.sent.single().keys)
        assertEquals("2026-12-02T09:00:00Z", registry.list().single().lastSeen?.toString(), "время связи по умолчанию")

        registry.touch(pc)
        assertEquals(setOf("id", "name", "platform", "last_seen", "updated_at"), table.sent.single().keys)
    }

    @Test
    fun `повторная привязка снимает отвязку новой строкой`() = runBlocking {
        val table = FakeTable()
        val registry = RemoteDeviceRegistry(table) { at }
        registry.touch(pc)
        registry.revoke(pc.id)
        assertTrue(registry.isRevoked(pc.id))

        registry.register(pc)
        assertFalse(registry.isRevoked(pc.id), "после явного входа устройство снова в списке")
        assertEquals("DESKTOP-NOVA", registry.list().single().name)
    }

    /** Таблица в памяти: обновление меняет только присланные поля, как merge-duplicates в PostgREST. */
    private class FakeTable : RemoteDataSource {
        val rows = LinkedHashMap<String, MutableMap<String, JsonPrimitive>>()
        var sent: List<JsonObject> = emptyList()

        override suspend fun upsert(table: String, rows: List<JsonObject>) {
            sent = rows
            rows.forEach { row ->
                val id = row["id"]?.toString()?.trim('"') ?: return@forEach
                val target = this.rows.getOrPut(id) { mutableMapOf("last_seen" to JsonPrimitive("2026-12-02T09:00:00Z")) }
                row.forEach { (k, v) -> (v as? JsonPrimitive)?.let { target[k] = it } }
            }
        }

        override suspend fun fetchChanges(table: String, since: Instant?, afterId: String?, limit: Int): List<JsonObject> =
            rows.map { (id, fields) -> JsonObject(fields + ("id" to JsonPrimitive(id))) }

        override suspend fun fetchSingle(table: String): JsonObject? = fetchChanges(table, null, null, 1).firstOrNull()

        override suspend fun delete(table: String, id: String) {
            rows.remove(id)
        }
    }
}
