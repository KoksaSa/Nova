package ai.nova.desktop

import ai.nova.core.auth.AuthException
import ai.nova.core.auth.AuthManager
import ai.nova.core.auth.DeviceLinkClient
import ai.nova.core.crypto.AccountCrypto
import ai.nova.core.auth.DevicePairing
import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Связка с телефоном по QR: компьютер показывает код, телефон сканирует его и подтверждает,
 * компьютер получает собственную сессию того же аккаунта.
 *
 * Пока код не подтверждён, компьютер опрашивает сервер раз в две секунды. Код живёт пять минут,
 * затем сам меняется на новый — QR на экране не «протухает» без подсказки.
 */
class DevicePairingController(
    private val client: () -> DeviceLinkClient?,
    private val auth: AuthManager,
    private val scope: CoroutineScope,
    /** Ключ шифрования, который телефон передал вместе со связкой. */
    private val onKey: (ByteArray) -> Unit,
    private val onLinked: suspend () -> Unit,
) {
    sealed interface State {
        data object Idle : State
        /** Ждём подтверждения с телефона; [expiresAt] — когда код сменится на новый. */
        data class Waiting(val pairing: DevicePairing, val expiresAt: Instant) : State
        data class Linked(val email: String) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    /** Показать QR и ждать телефон. Повторный вызов перезапускает код. */
    fun start() {
        job?.cancel()
        job = scope.launch { run() }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.value = State.Idle
    }

    private suspend fun run() {
        val link = client() ?: run {
            _state.value = State.Failed("Связка недоступна: в сборке не задан сервер Нова.")
            return
        }
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val pairing = try {
                link.create()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                _state.value = State.Failed(e.message ?: "Сервер не отвечает")
                return
            }
            failures = 0
            val expiresAt = Instant.now().plusSeconds(pairing.ttlSeconds.toLong())
            _state.value = State.Waiting(pairing, expiresAt)
            while (Instant.now().isBefore(expiresAt)) {
                delay(POLL_MS)
                val claimed = try {
                    link.claim(pairing)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AuthException.LinkExpired) {
                    break // код просрочен сервером — сразу новый
                } catch (e: AuthException) {
                    // Нет сети или сервер прилёг: несколько попыток, потом честно сообщаем.
                    if (++failures >= MAX_FAILURES) {
                        _state.value = State.Failed(e.message ?: "Сервер не отвечает")
                        return
                    }
                    null
                }
                if (claimed != null) {
                    auth.adopt(claimed.session)
                    // Ключ приходит завёрнутым в секрет этого QR: сервер его не читал.
                    claimed.keyBlob?.let { blob ->
                        runCatching { onKey(AccountCrypto.decrypt(blob, AccountCrypto.pairingKey(pairing.secret))) }
                            .onFailure { Logger.w(TAG, "Ключ шифрования из связки не развернулся — понадобится пароль", it) }
                    }
                    _state.value = State.Linked(claimed.session.email)
                    Logger.i(TAG, "Компьютер подключён к аккаунту ${claimed.session.email}")
                    // Синхронизация идёт отдельной задачей: экран «Аккаунт» тут же перерисовывается
                    // на «вошли», вызывается cancel(), и синхронизация в этой корутине была бы отменена.
                    scope.launch {
                        runCatching { onLinked() }
                            .onFailure { Logger.w(TAG, "Обмен с телефоном после связки не удался", it) }
                    }
                    return
                }
            }
        }
    }

    private companion object {
        const val TAG = "Pairing"
        const val POLL_MS = 2_000L
        const val MAX_FAILURES = 5
    }
}
