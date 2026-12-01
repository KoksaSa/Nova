package ai.nova.app.voice

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import ai.nova.app.device.BackgroundLauncher
import ai.nova.app.settings.SettingsRepository
import ai.nova.core.util.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Подсветка краёв экрана: вспышка, когда Нова услышала обращение, и мерцание, пока думает.
 *
 * Работает только на заблокированном/погашенном экране: там нет сферы и окна ассистента.
 * Показывается прозрачным окном [EdgeGlowActivity] поверх блокировки; для запуска из фона
 * нужно разрешение «Поверх других приложений» — как у окна ассистента.
 */
class EdgeGlowController(
    private val context: Context,
    private val settings: SettingsRepository,
    private val launcher: BackgroundLauncher,
) {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Метка последнего «услышала»: по ней окно проигрывает короткую вспышку. */
    private val _heardAt = MutableStateFlow(0L)
    val heardAt: StateFlow<Long> = _heardAt.asStateFlow()

    @Volatile private var launched = false
    @Volatile private var wanted = false
    private val main = Handler(Looper.getMainLooper())

    /** Короткая вспышка: Нова услышала обращение. */
    fun heard() {
        _heardAt.value = System.currentTimeMillis()
        showIfNeeded()
    }

    /** Включить подсветку, если она разрешена и экран заблокирован/погашен. */
    fun showIfNeeded() {
        wanted = true
        // Wake word приходит с потока распознавания: окно Android нужно открывать с главного.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { showOnMain() }
            return
        }
        showOnMain()
    }

    private fun showOnMain() {
        if (!wanted) return
        if (!settings.settings.value.edgeGlow) {
            wanted = false
            return
        }
        if (!isLockedOrScreenOff()) return
        if (!Settings.canDrawOverlays(context)) {
            Logger.w(TAG, "Нет разрешения «Поверх других приложений» — подсветка не показана")
            wanted = false
            return
        }
        _active.value = true
        if (launched) return
        val opened = runCatching { launcher.launch(Intent(context, EdgeGlowActivity::class.java)) }.getOrDefault(false)
        launched = opened
        if (!opened) {
            wanted = false
            _active.value = false
            Logger.w(TAG, "Android не разрешил открыть подсветку поверх блокировки")
        }
    }

    /** Погасить после ответа, «стоп» или возврата к ожиданию имени. */
    fun hide() {
        wanted = false
        _active.value = false
        _heardAt.value = 0L
    }

    fun onActivityCreated() {
        launched = true
    }

    fun onActivityDestroyed() {
        launched = false
        wanted = false
        _active.value = false
        _heardAt.value = 0L
    }

    private fun isLockedOrScreenOff(): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        val interactive = power?.isInteractive ?: true
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return !interactive || keyguard?.isKeyguardLocked == true
    }

    private companion object {
        private const val TAG = "EdgeGlow"
    }
}
