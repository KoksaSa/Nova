package ai.nova.core.sync

import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/**
 * Синхронизация, которая помнит об устройствах аккаунта: перед обменом проверяет,
 * не отвязали ли это устройство с другого (тогда выход из аккаунта), а после удачного
 * обмена отмечает время связи, чтобы устройство было видно в списке.
 */
class DeviceSync(
    private val engine: SyncEngine,
    /** Клиент создаётся на каждый обмен: адрес базы может меняться в настройках. */
    private val devices: () -> DeviceRegistry,
    private val identity: () -> DeviceIdentity?,
    /** Что сделать с отвязанным устройством: выйти из аккаунта и забыть ключ. */
    private val onRevoked: suspend () -> Unit,
    private val clock: () -> Instant = Instant::now,
) {
    val status: StateFlow<SyncStatus> get() = engine.status

    suspend fun sync(): SyncReport {
        val me = identity()
        if (me != null && runCatching { devices().isRevoked(me.id) }.getOrDefault(false)) {
            runCatching { onRevoked() }
            return SyncReport(error = "Устройство отвязано от аккаунта", finishedAt = clock())
        }
        val report = engine.sync()
        if (report.ok && me != null) runCatching { devices().touch(me) }
        return report
    }
}
