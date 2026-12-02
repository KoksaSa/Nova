package ai.nova.app.voice

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import ai.nova.app.NovaApp
import ai.nova.app.R
import ai.nova.app.reminders.Notifications
import ai.nova.app.ui.MainActivity
import ai.nova.core.assistant.GlobalAction
import ai.nova.core.assistant.InputSource
import ai.nova.core.assistant.LocalCommandParser
import ai.nova.core.nlp.WakeWordMatcher
import ai.nova.core.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService

/**
 * Фоновое ожидание имени ассистента («Нова, …»).
 *
 * Как это работает и почему так:
 *  - Android разрешает сторонним приложениям постоянный доступ к микрофону в фоне только из foreground service
 *    типа `microphone` с постоянным уведомлением; запускать его можно, пока приложение на экране (Android 14+).
 *  - Системный «аппаратный» hotword (HotwordDetectionService) доступен только предустановленным ассистентам.
 *  - Поэтому используется офлайн-распознавание Vosk прямо на устройстве: звук не покидает телефон,
 *    а имя ассистента можно поменять на любое слово.
 *  - Команда после имени распознаётся тем же Vosk («Нова, запиши расход 500 рублей»);
 *    если после имени пауза — звучит сигнал, и следующая фраза считается командой.
 */
class WakeWordService : LifecycleService() {

    private enum class Mode { WAITING, COMMAND, PROCESSING }

    private val container get() = (application as NovaApp).container
    private var speechService: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var matcher = WakeWordMatcher("Нова", aliases = WakeWordMatcher.misheardAliases("Нова"))
    @Volatile private var mode = Mode.WAITING
    @Volatile private var commandDeadline = 0L
    /** Сколько реплик подряд прошло без повторного обращения по имени. */
    private var followUps = 0
    private var tone: ToneGenerator? = null
    /** Распознавание уже запускается — повторный startService не должен создавать второй микрофон. */
    private var initialized = false

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            // appScope, а не lifecycleScope: запись не должна отмениться вместе с сервисом.
            container.edgeGlow.hide()
            container.appScope.launch { container.settings.setWakeWord(false) }
            stopSelf()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Logger.w(TAG, "Нет разрешения на микрофон — фоновое прослушивание не запущено")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, Notifications.LISTENING_ID, notification(getString(R.string.wake_command_starting)),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            // Android 14+: запуск из фона запрещён — пользователь включит прослушивание, открыв приложение.
            Logger.w(TAG, "Не удалось запустить foreground service", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!initialized) {
            initialized = true
            lifecycleScope.launch { startRecognition() }
            lifecycleScope.launch { watchdog() }
            lifecycleScope.launch {
                // Экранное распознавание забирает микрофон — освобождаем его и возвращаемся после.
                container.voice.uiListening.collect { busy -> if (busy) stopVosk() else if (speechService == null && running) startVosk() }
            }
        }
        return START_STICKY
    }

    private suspend fun startRecognition() {
        val name = container.settings.current().assistantName
        matcher = WakeWordMatcher(name, aliases = WakeWordMatcher.misheardAliases(name))
        updateNotification(getString(R.string.wake_listening, name))
        val model = withContext(Dispatchers.Default) { if (container.voskModels.ensureReady()) container.voskEngine.model() else null }
        if (model == null) {
            Logger.w(TAG, "Модель Vosk не загружена")
            updateNotification(getString(R.string.wake_model_missing))
            stopSelf()
            return
        }
        recognizer = try {
            Recognizer(model, VoskSpeechProvider.SAMPLE_RATE)
        } catch (e: Exception) {
            Logger.e(TAG, "Не удалось создать распознаватель", e)
            stopSelf()
            return
        }
        startVosk()
    }

    private fun startVosk() {
        val rec = recognizer ?: return
        if (speechService != null) return
        try {
            rec.reset()
            speechService = SpeechService(rec, VoskSpeechProvider.SAMPLE_RATE).also { it.startListening(listener) }
            container.voice.wakeHoldsMic.value = true
        } catch (e: Exception) {
            Logger.e(TAG, "Не удалось открыть микрофон", e)
        }
    }

    private fun stopVosk() {
        speechService?.let { runCatching { it.stop() }; runCatching { it.shutdown() } }
        speechService = null
        container.voice.wakeHoldsMic.value = false
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {
            // Пока Нова отвечает, микрофон слушает только «стоп». В промежуточный результат попадает и её собственный
            // голос, поэтому смотрим на конец фразы: иначе «стоп» приходилось повторять, пока распознаватель не сбросится.
            if (mode != Mode.PROCESSING) return
            val partial = voskText(hypothesis, "partial")
            // Позвали по имени, пока Нова говорила: замолкаем и слушаем команду, разговор не заканчиваем.
            if (StopWords.endsWithStop(partial, matcherName)) userStopped()
            else if (StopWords.isName(partial, matcherName)) container.voice.interruptSpeech()
        }

        override fun onResult(hypothesis: String?) {
            val text = voskText(hypothesis, "text")
            if (text.isEmpty()) return
            when (mode) {
                Mode.WAITING -> {
                    followUps = 0
                    val match = matcher.match(text)
                    when {
                        match != null && match.command.split(" ").count { it.isNotBlank() } >= 1 -> {
                            val command = match.command
                            if (endsByVoice(command)) stopCommandMode() else dispatch(command)
                        }
                        // Экран погас или заблокирован — окна ассистента не видно: отвечаем голосом «Слушаю».
                        match != null || matcher.containsWakeWord(text) -> {
                            val visible = screenVisible()
                            if (!visible || !openAssistWindow()) enterCommandMode(announce = !visible)
                        }
                    }
                }
                Mode.COMMAND -> {
                    val command = matcher.match(text)?.command?.ifBlank { null } ?: text
                    if (endsByVoice(command)) stopCommandMode() else dispatch(command)
                }
                Mode.PROCESSING -> {
                    if (StopWords.endsWithStop(text, matcherName)) userStopped()
                    else if (StopWords.isName(text, matcherName)) container.voice.interruptSpeech()
                }
            }
        }

        override fun onFinalResult(hypothesis: String?) = onResult(hypothesis)
        override fun onError(exception: Exception?) { Logger.w(TAG, "Ошибка Vosk: ${exception?.message}") }
        override fun onTimeout() = Unit
    }

    /**
     * Только имя без команды: если можно — открываем окно ассистента поверх текущего приложения
     * (оно само слушает дальше и показывает ответы). Иначе — сигнал и ждём команду здесь.
     */
    private fun openAssistWindow(): Boolean {
        if (!container.launcher.canLaunch()) return false
        val intent = Intent(this, ai.nova.app.assist.AssistActivity::class.java).setAction(Intent.ACTION_ASSIST)
        return container.launcher.launch(intent)
    }

    /** Экран включён и телефон разблокирован — тогда пользователь видит интерфейс и подсказку на экране. */
    private fun screenVisible(): Boolean {
        val interactive = getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true
        return interactive && !container.isLocked()
    }

    private fun enterCommandMode(announce: Boolean = false) {
        mode = Mode.COMMAND
        stoppedByUser = false
        commandDeadline = System.currentTimeMillis() + COMMAND_WINDOW_MS
        updateNotification(getString(R.string.wake_command))
        container.edgeGlow.showIfNeeded()
        if (announce) sayListening() else beep()
    }

    /**
     * Экран заблокирован — пользователь не видит ни орб, ни окно ассистента: подтверждаем голосом «Слушаю».
     * Свой голос не должен попасть в распознавание, поэтому на время подсказки микрофон на паузе,
     * а после неё распознаватель сбрасывается — команда иначе получила бы хвост «слушаю».
     */
    private fun sayListening() {
        if (!container.settings.settings.value.ttsEnabled) { beep(); return }
        lifecycleScope.launch {
            speechService?.setPause(true)
            runCatching { container.speech.speak(getString(R.string.wake_listening_cue)) }
            delay(250)
            recognizer?.reset()
            speechService?.setPause(false)
            // Отсчёт окна команды начинается после подсказки, а не во время неё.
            commandDeadline = System.currentTimeMillis() + COMMAND_WINDOW_MS
        }
    }

    @Volatile private var stoppedByUser = false
    private val matcherName get() = container.settings.settings.value.assistantName

    /** «Стоп» во время ответа: замолкаем и возвращаемся к ожиданию имени. */
    private fun userStopped() {
        if (stoppedByUser) return
        stoppedByUser = true
        val glowWasOn = container.edgeGlow.active.value
        container.edgeGlow.hide()
        if (glowWasOn) turnScreenOff()
        container.voice.stop()
    }

    /** Стоп/«пока» в режиме ожидания команды: прекращаем диалог и гасим экран. */
    private fun stopCommandMode() {
        if (stoppedByUser) return
        stoppedByUser = true
        val glowWasOn = container.edgeGlow.active.value
        container.edgeGlow.hide()
        if (glowWasOn) turnScreenOff()
        container.voice.stop()
        backToWaiting()
    }

    private fun endsByVoice(text: String): Boolean =
        StopWords.isStop(text, matcherName) || LocalCommandParser.isDialogEnd(text)

    /**
     * Погасить экран после «стоп». Обычному приложению Android это запрещает:
     * сначала пробуем спецвозможности Нова, затем Shizuku. Если нет ни того, ни другого —
     * экран останется включённым, но рамка уже погашена.
     */
    private fun turnScreenOff() {
        container.appScope.launch {
            // Даём окну подсветки погасить KEEP_SCREEN_ON, иначе экран может не уснуть.
            delay(350)
            val locked = runCatching {
                ai.nova.app.device.NovaAccessibilityService.perform(GlobalAction.LOCK)
            }.getOrNull()
            if (locked != true) {
                withContext(Dispatchers.IO) { runCatching { container.systemAccess.sleepScreen() } }
            }
        }
    }

    private fun dispatch(command: String) {
        mode = Mode.PROCESSING
        stoppedByUser = false
        // Пока Нова думает и отвечает, на блокировке горят края экрана.
        container.edgeGlow.showIfNeeded()
        // Микрофон не выключаем: во время ответа распознаётся только «стоп», остальное (в том числе голос Нова) игнорируется.
        updateNotification(getString(R.string.wake_thinking))
        lifecycleScope.launch {
            val reply = try {
                container.voice.handleRecognized(command, InputSource.WAKE_WORD)
            } catch (e: Exception) {
                Logger.e(TAG, "Ошибка обработки команды", e)
                null
            }
            delay(300)
            // Сбрасываем хвост собственного ответа; на время сброса распознавание на паузе (без гонки потоков).
            speechService?.setPause(true)
            recognizer?.reset()
            speechService?.setPause(false)
            val s = container.settings.settings.value
            val wantsMore = reply != null && reply.expectFollowUp && !reply.endsDialog && !reply.mediaPlaying &&
                (s.dialogModeEnabled || reply.awaitingAnswer || reply.awaitingConfirmation)
            if (wantsMore && !stoppedByUser && followUps < MAX_FOLLOW_UPS) {
                followUps++
                enterCommandMode()
            } else {
                backToWaiting()
            }
        }
    }

    private suspend fun watchdog() {
        while (true) {
            delay(1000)
            if (mode == Mode.COMMAND && System.currentTimeMillis() > commandDeadline) backToWaiting()
        }
    }

    /** Возврат к ожиданию имени: диалог закончен (тишина, лимит), ассистент выходит из режима диалога. */
    private fun backToWaiting() {
        mode = Mode.WAITING
        followUps = 0
        stoppedByUser = false
        container.edgeGlow.hide()
        lifecycleScope.launch { container.voice.endDialog() }
        updateNotification(getString(R.string.wake_listening, container.settings.settings.value.assistantName))
    }

    private fun beep() {
        // Щелчок включённой микрофона можно выключить в настройках: он сбивает и разговор, и музыку.
        if (!container.settings.settings.value.micSound) return
        runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, Notifications.CHANNEL_LISTENING)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.wake_stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(text: String) {
        Notifications.notifySafely(this, Notifications.LISTENING_ID, notification(text))
    }

    override fun onDestroy() {
        running = false
        container.edgeGlow.hide()
        stopVosk()
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { tone?.release() }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WakeWord"
        private const val ACTION_STOP = "ai.nova.action.STOP_WAKE"
        private const val COMMAND_WINDOW_MS = 8_000L
        private const val MAX_FOLLOW_UPS = 12

        @Volatile var running = false
            private set

        /** Запускать только когда приложение на экране (ограничение Android 14+ для микрофона). */
        fun start(context: Context) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java)) }
                .onFailure { Logger.w(TAG, "Не удалось запустить сервис", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}
