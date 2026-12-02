package ai.nova.core.sync

import ai.nova.core.data.parseInstant
import ai.nova.core.remote.RemoteDataSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/** Постоянные координаты этого устройства: id переживает перезапуски, имя видит человек. */
data class DeviceIdentity(val id: String, val name: String, val platform: String)

/** Устройство аккаунта, каким его видно с других устройств. */
data class SyncDevice(
    val id: String,
    val name: String,
    val platform: String,
    val lastSeen: Instant?,
    val revoked: Boolean,
)

/**
 * Список устройств аккаунта: кто с ним синхронизируется и когда выходил на связь.
 *
 * Строки этой таблицы не шифруются — в них нет содержимого записей, а список должен
 * быть виден и без введённого пароля (чтобы можно было отвязать чужой компьютер).
 */
interface DeviceRegistry {
    suspend fun list(): List<SyncDevice>

    suspend fun isRevoked(id: String): Boolean

    /** Отметить, что устройство на связи: обновляет имя и время, отвязку не снимает. */
    suspend fun touch(device: DeviceIdentity)

    /** Отвязать устройство: при следующем обмене оно выйдет из аккаунта. */
    suspend fun revoke(id: String)

    /** Явный вход на устройстве (в том числе повторный после отвязки). */
    suspend fun register(device: DeviceIdentity)
}

class RemoteDeviceRegistry(
    private val remote: RemoteDataSource,
    private val clock: () -> Instant = Instant::now,
) : DeviceRegistry {

    override suspend fun list(): List<SyncDevice> =
        remote.fetchChanges(TABLE, null, null, LIMIT).mapNotNull { row ->
            val id = row.str("id") ?: return@mapNotNull null
            SyncDevice(
                id = id,
                name = row.str("name").orEmpty(),
                platform = row.str("platform").orEmpty(),
                lastSeen = row.str("last_seen")?.let(::parseInstant),
                revoked = (row["revoked"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        }.sortedByDescending { it.lastSeen }

    override suspend fun isRevoked(id: String): Boolean =
        list().any { it.id == id && it.revoked }

    override suspend fun touch(device: DeviceIdentity) {
        val now = clock().toString()
        // Поля revoked в теле нет: перезапись не должна снимать отвязку.
        remote.upsert(
            TABLE,
            listOf(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(device.id),
                        "name" to JsonPrimitive(device.name.take(NAME_LIMIT)),
                        "platform" to JsonPrimitive(device.platform.take(PLATFORM_LIMIT)),
                        "last_seen" to JsonPrimitive(now),
                        "updated_at" to JsonPrimitive(now),
                    ),
                ),
            ),
        )
    }

    override suspend fun revoke(id: String) {
        val now = clock().toString()
        remote.upsert(
            TABLE,
            listOf(JsonObject(mapOf("id" to JsonPrimitive(id), "revoked" to JsonPrimitive(true), "updated_at" to JsonPrimitive(now)))),
        )
    }

    override suspend fun register(device: DeviceIdentity) {
        // Отвязку нельзя снять обновлением строки (сторож на сервере не даст), поэтому
        // повторная привязка — это новая строка.
        runCatching { remote.delete(TABLE, device.id) }
        touch(device)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val TABLE = "sync_devices"
        const val LIMIT = 200
        const val NAME_LIMIT = 120
        const val PLATFORM_LIMIT = 32
    }
}
