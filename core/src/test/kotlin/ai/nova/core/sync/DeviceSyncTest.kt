package ai.nova.core.sync

import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.model.NoteKind
import ai.nova.core.util.FixedTimeSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceSyncTest {
    private val time = FixedTimeSource(Instant.parse("2026-09-25T09:00:00Z"), ZoneId.of("Europe/Moscow"))
    private val me = DeviceIdentity("phone-1", "Pixel 8", "android")

    private fun device(): LocalStore =
        LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) }, time, Dispatchers.Unconfined)

    /** Реестр в памяти: помнит отметки о связи и отвязку. */
    private class FakeRegistry(var revoked: Boolean = false) : DeviceRegistry {
        val touched = mutableListOf<DeviceIdentity>()
        val unlinked = mutableListOf<String>()

        override suspend fun list(): List<SyncDevice> = emptyList()
        override suspend fun isRevoked(id: String): Boolean = revoked
        override suspend fun touch(device: DeviceIdentity) { touched += device }
        override suspend fun revoke(id: String) { unlinked += id; revoked = true }
        override suspend fun register(device: DeviceIdentity) { revoked = false }
    }

    @Test
    fun `отвязанное устройство выходит из аккаунта и не выгружает записи`() = runTest {
        val server = FakeSupabase()
        val store = device()
        store.notes.create(NoteKind.NOTE, "Секрет", "то, что не должно уехать")
        val registry = FakeRegistry(revoked = true)
        var signedOut = false

        val sync = DeviceSync(
            engine = SyncEngine(store, server.remoteFor("user-a"), userId = { "user-a" }),
            devices = { registry },
            identity = { me },
            onRevoked = { signedOut = true },
        )
        val report = sync.sync()

        assertTrue(signedOut, "отвязанное устройство должно выйти из аккаунта")
        assertNotNull(report.error)
        assertTrue(server.tables.isEmpty(), "отвязанное устройство ничего не отправило")
        assertTrue(registry.touched.isEmpty(), "отвязанное устройство не отмечается на связи")
    }

    @Test
    fun `после удачного обмена устройство отмечается на связи`() = runTest {
        val server = FakeSupabase()
        val store = device()
        store.notes.create(NoteKind.NOTE, "Купить хлеб", "и молоко")
        val registry = FakeRegistry()

        val sync = DeviceSync(
            engine = SyncEngine(store, server.remoteFor("user-a"), userId = { "user-a" }),
            devices = { registry },
            identity = { me },
            onRevoked = { error("не должно вызываться") },
        )
        val report = sync.sync()

        assertTrue(report.ok)
        assertEquals(listOf(me), registry.touched)
        assertEquals(1, server.tables["notes"]?.size)
    }
}
