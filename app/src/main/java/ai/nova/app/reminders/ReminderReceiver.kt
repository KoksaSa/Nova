package ai.nova.app.reminders

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ai.nova.app.AppContainer
import ai.nova.app.NovaApp
import ai.nova.app.R
import ai.nova.app.settings.AppSettings
import ai.nova.app.ui.MainActivity
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.Routine
import ai.nova.core.voice.SpeechText
import ai.nova.core.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Срабатывание напоминания: уведомление + перенос следующего повтора. Действия «Готово» и «Отложить». */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val app = context.applicationContext as NovaApp
        val pending = goAsync()
        app.container.appScope.launch(Dispatchers.IO) {
            try {
                val c = app.container
                when (intent.action) {
                    ACTION_FIRE -> fire(context, c, id)
                    ACTION_DONE -> {
                        Notifications.cancel(context, notificationId(id))
                        // «Готово» останавливает и настойчивые повторы, и критичный будильник.
                        c.nags.clear(id)
                        c.nags.clearCritical(id)
                        c.pending.clear(id)
                        context.stopService(Intent(context, ai.nova.app.media.RingService::class.java))
                        AlarmActivity.finishIfShowing(id)
                        c.store.reminders.get(id)?.let { r ->
                            if (r.recurrence == null && r.active) {
                                c.store.reminders.update(r.copy(active = false))
                                c.reminderScheduler.cancel(id)
                            }
                        }
                    }
                    ACTION_SNOOZE, ACTION_SNOOZE_HOUR -> {
                        Notifications.cancel(context, notificationId(id))
                        // Отложили — сигнал замолкает, но уровень важности остаётся до «Готово».
                        c.pending.clear(id)
                        context.stopService(Intent(context, ai.nova.app.media.RingService::class.java))
                        AlarmActivity.finishIfShowing(id)
                        val minutes = if (intent.action == ACTION_SNOOZE_HOUR) 60L else SNOOZE_MINUTES
                        c.store.reminders.get(id)?.let { r ->
                            val snoozed = c.store.reminders.update(r.copy(triggerAt = Instant.now().plusSeconds(minutes * 60), active = true))
                            c.reminderScheduler.schedule(snoozed)
                        }
                    }
                    ACTION_TOMORROW -> {
                        Notifications.cancel(context, notificationId(id))
                        c.nags.clear(id)
                        c.nags.clearCritical(id)
                        c.pending.clear(id)
                        context.stopService(Intent(context, ai.nova.app.media.RingService::class.java))
                        AlarmActivity.finishIfShowing(id)
                        c.store.reminders.get(id)?.let { r ->
                            val zone = runCatching { ZoneId.of(r.timeZone) }.getOrDefault(ZoneId.systemDefault())
                            var next = r.triggerAt.atZone(zone).plusDays(1)
                            while (!next.toInstant().isAfter(Instant.now())) next = next.plusDays(1)
                            c.reminderScheduler.schedule(c.store.reminders.update(r.copy(triggerAt = next.toInstant(), active = true)))
                        }
                    }
                }
            } catch (e: Exception) {
                Logger.e(TAG, "Ошибка обработки напоминания", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "Reminder"
        const val ACTION_FIRE = "ai.nova.action.REMINDER_FIRE"
        const val ACTION_DONE = "ai.nova.action.REMINDER_DONE"
        const val ACTION_SNOOZE = "ai.nova.action.REMINDER_SNOOZE"
        const val ACTION_SNOOZE_HOUR = "ai.nova.action.REMINDER_SNOOZE_HOUR"
        const val ACTION_TOMORROW = "ai.nova.action.REMINDER_TOMORROW"
        const val EXTRA_ID = "reminder_id"
        const val EXTRA_TEXT = "reminder_text"
        private const val SNOOZE_MINUTES = 10L
        /** Опоздание меньше этого порога не показываем: будильники системы и так плавают на минуту. */
        private val LATE_NOTE_AFTER = Duration.ofMinutes(2)
        private const val EARLY_TOLERANCE_SECONDS = 5L
        private val ROUTINE_LATE_LIMIT: Duration = Duration.ofHours(3)
        /** Сколько ждём выполнения сценария. Меньше минуты не хватало: новости с контактами не успевали. */
        private const val ROUTINE_TIMEOUT_MS = 90_000L
        private const val SPEAK_TIMEOUT_MS = 30_000L

        /** «45 минут», «2 часа 10 минут»: опоздание сценария человеку понятнее в часах и минутах. */
        private fun delayText(d: Duration): String {
            val minutes = d.toMinutes().coerceAtLeast(0)
            val hours = minutes / 60
            val rest = minutes % 60
            return when {
                hours == 0L -> RuFormat.count(minutes.toInt(), "минуту", "минуты", "минут")
                rest == 0L -> RuFormat.count(hours.toInt(), "час", "часа", "часов")
                else -> RuFormat.count(hours.toInt(), "час", "часа", "часов") + " " +
                    RuFormat.count(rest.toInt(), "минуту", "минуты", "минут")
            }
        }
        fun notificationId(id: String) = 5000 + (id.hashCode() and 0x0fffffff) % 100000

        /** Android 14+ выдаёт полный экран только при разрешении USE_FULL_SCREEN_INTENT; ниже — всегда можно. */
        fun canFullScreen(context: Context): Boolean =
            Build.VERSION.SDK_INT < 34 || NotificationManagerCompat.from(context).canUseFullScreenIntent()

        /** Разрешение на полный экран выключено — объясняем, что включить, вместо тихого «не сработало». */
        private fun fullScreenHint(context: Context, id: String) {
            val open = PendingIntent.getActivity(
                context, notificationId(id) + 1,
                Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + context.packageName)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, Notifications.CHANNEL_SYSTEM)
                .setSmallIcon(R.drawable.ic_stat_nova)
                .setContentTitle("Критичное напоминание без полного экрана")
                .setContentText("Разрешите «Полноэкранные уведомления» — и Нова сможет включать экран и звонить.")
                .setStyle(NotificationCompat.BigTextStyle().bigText("Разрешите «Полноэкранные уведомления» в настройках Нова — и критичные напоминания будут включать экран и звонить до «Готово»."))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            Notifications.notifySafely(context, notificationId(id) + 1, n)
        }

        /** Будильник и страховка ([ReminderWatchdog]) могут прийти одновременно: срабатывание одно за другим, не вместе. */
        private val fireLock = Mutex()

        /**
         * Срабатывание: уведомление, отметка «сработало» и перенос повторяющегося. Общее для будильника и страховки:
         * что бы ни сработало первым, второй раз уведомление не покажется (напоминание уже неактивно или перенесено вперёд).
         */
        suspend fun fire(context: Context, c: AppContainer, id: String) {
            // Настройки могли ещё не загрузиться: будильник поднимает приложение с нуля.
            c.awaitReady()
            val s = c.settings.current()
            val fired = fireLock.withLock {
                val reminder = c.store.reminders.get(id) ?: return
                val now = Instant.now()
                if (!reminder.active) return
                // Будильник пришёл раньше срока (смена часового пояса, ручные часы, чужая прошивка): не теряем его,
                // а ставим заново — иначе напоминание не сработает уже никогда.
                if (reminder.triggerAt.isAfter(now.plusSeconds(EARLY_TOLERANCE_SECONDS))) {
                    Logger.i(TAG, "Напоминание пришло раньше срока — переставляю: " + reminder.text.take(40))
                    c.reminderScheduler.schedule(reminder)
                    return
                }
                val late = reminder.lateBy(now)
                // Сценарий по расписанию: не уведомление, а выполнение команд (вне блокировки — он может идти долго).
                if (reminder.text.startsWith(Routine.SCHEDULE_PREFIX)) {
                    // Сценарий удалили, а расписание осталось: снимаем его молча, иначе каждый день
                    // приходило бы «не удалось выполнить сценарий».
                    if (!routineExists(c, reminder.text)) {
                        c.store.reminders.delete(id)
                        c.reminderScheduler.cancel(id)
                        return
                    }
                    c.store.reminders.markFired(id, now)?.let { if (it.active) c.reminderScheduler.schedule(it) }
                    // Телефон был выключен и проснулся через несколько часов — утреннее радио в полдень не нужно,
                    // но и молчать нельзя: человек ждал сценарий и должен узнать, почему его нет.
                    if (late > ROUTINE_LATE_LIMIT) return@withLock Fired(routine = reminder.text, skippedLate = late)
                    return@withLock Fired(routine = reminder.text, late = late)
                }
                // Напоминание к сроку задачи, а задача уже выполнена или удалена — молча снимаем.
                if (ai.nova.core.assistant.TaskReminders.obsolete(reminder.text, c.store.tasks)) {
                    c.store.reminders.markFired(id, now)
                    return
                }
                val zone = runCatching { ZoneId.of(reminder.timeZone) }.getOrDefault(ZoneId.systemDefault())
                var text = if (late > LATE_NOTE_AFTER) {
                    reminder.text + "\nБыло в " + RuFormat.time(reminder.triggerAt.atZone(zone).toLocalTime())
                } else reminder.text
                val repeatsBefore = c.nags.repeats(id)
                if (repeatsBefore != null && repeatsBefore > 0) text += "\nНапоминаю снова ($repeatsBefore из ${NagStore.MAX_REPEATS})"
                val critical = c.nags.isCritical(id)
                show(context, id, text, recurring = reminder.recurrence != null, critical = critical)
                // Пока не нажали «Готово» или «Отложить», напоминание считается неподтверждённым — «Мой день» его посчитает.
                c.pending.mark(id, now)
                val fired = c.store.reminders.markFired(id, now)
                fired?.let { if (it.active) c.reminderScheduler.schedule(it) }
                // Настойчивое: пока не нажали «Готово», ещё раз через 10 минут (не больше MAX_REPEATS раз).
                if (repeatsBefore != null) {
                    if (repeatsBefore < NagStore.MAX_REPEATS) {
                        c.nags.bump(id)
                        val again = c.store.reminders.update((fired ?: reminder).copy(active = true, triggerAt = now.plusSeconds(NagStore.INTERVAL_MINUTES * 60)))
                        c.reminderScheduler.schedule(again)
                    } else c.nags.clear(id)
                }
                // Критичные звонят через RingService по потоку будильника — голосом их не дублируем.
                Fired(speech = text.takeIf { shouldSpeak(context, c, s, critical) })
            }
            // Речь — уже без блокировки: иначе страховка ждала бы до 30 секунд.
            fired.routine?.let { if (fired.skippedLate != null) missedRoutine(context, c, id, it, fired.skippedLate) else runRoutine(context, c, id, it, fired.late) }
            fired.speech?.let { speakReminder(c, it) }
        }

        /** Что делать после блокировки: сценарий или озвучка обычного напоминания. */
        private data class Fired(
            val routine: String? = null,
            val speech: String? = null,
            /** Сценарий опоздал, но ещё в пределах разумного — об этом стоит сказать в уведомлении. */
            val late: Duration? = null,
            /** Сценарий безнадёжно опоздал: не выполняем, но и не молчим. */
            val skippedLate: Duration? = null,
        )

        /** Только для instrumented-тестов: перехват речи вместо реального синтезатора. */
        internal var speakOverride: (suspend (String) -> Unit)? = null

        /** Озвучивает напоминание, не задерживая срабатывание: синтезатор может думать долго. */
        private suspend fun speakReminder(c: AppContainer, text: String) {
            c.awaitReady()
            speakOverride?.let { return it(SpeechText.forSpeech(text)) }
            withTimeoutOrNull(SPEAK_TIMEOUT_MS) {
                runCatching { c.speech.speak(SpeechText.forSpeech(text)) }
                    .onFailure { Logger.w(TAG, "Напоминание не озвучено", it) }
            }
        }

        /** Озвучка для напоминаний мимо [fire] (геонапоминания): те же настройки и условия приватности. */
        internal suspend fun speakIfEnabled(context: Context, c: AppContainer, text: String) {
            c.awaitReady()
            if (!shouldSpeak(context, c, c.settings.current(), critical = false)) return
            speakReminder(c, text)
        }

        /**
         * Пора ли говорить: голос включён, напоминания вслух включены и условия приватности соблюдены.
         * Критичные напоминания звонят через RingService, их голосом не дублируем.
         */
        private fun shouldSpeak(context: Context, c: AppContainer, s: AppSettings, critical: Boolean): Boolean {
            if (critical || !s.ttsEnabled || !s.speakReminders) return false
            if (s.speakRemindersHeadphonesOnly && !headphonesConnected(context)) return false
            if (s.speakRemindersWhenLocked && !c.isLocked()) return false
            return true
        }

        /** Наушники подключены: проводные, Bluetooth или USB. Динамик телефона не считается. */
        @SuppressLint("InlinedApi")
        private fun headphonesConnected(context: Context): Boolean {
            val am = context.getSystemService(AudioManager::class.java) ?: return false
            return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { d ->
                when (d.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> true
                    else -> (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && d.type == AudioDeviceInfo.TYPE_USB_HEADSET) ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
            }
        }

        /** Есть ли ещё такой сценарий: расписание без сценария — осиротевшее напоминание. */
        private suspend fun routineExists(c: AppContainer, text: String): Boolean = runCatching {
            val key = Routine.normalize(text.removePrefix(Routine.SCHEDULE_PREFIX))
            c.store.routines.all().any { Routine.normalize(it.trigger) == key }
        }.getOrDefault(true)

        /**
         * Выполняет сценарий: приветствие по имени, полный текст в историю общения, озвучка целиком
         * и уведомление, по нажатию открывающее чат. Раньше результат был только в пуше и обрезался.
         */
        private suspend fun runRoutine(context: Context, c: AppContainer, id: String, text: String, late: Duration? = null) {
            c.awaitReady()
            val title = text.removePrefix(Routine.SCHEDULE_PREFIX)
            // Опоздали, но не сильно (телефон включили через полчаса): выполняем и честно говорим, что поздно.
            val suffix = if (late != null && late > LATE_NOTE_AFTER) " · опоздала на " + delayText(late) else ""
            val reply = withTimeoutOrNull(ROUTINE_TIMEOUT_MS) { c.engine.runScheduledRoutine(text) }
            if (reply == null) {
                // Молчать нельзя: раз напоминание сработало, человек ждёт сценарий, а не тишину.
                SummaryDelivery.deliver(
                    context, c, notificationId(id),
                    title = "Сценарий: $title$suffix",
                    text = "Не удалось выполнить сценарий за отведённое время. Попробуйте сказать «$title» голосом.",
                )
                return
            }
            val body = reply.text.substringAfter('\n', reply.text)
            SummaryDelivery.deliver(context, c, notificationId(id), title = "Сценарий: $title$suffix", text = body)
        }

        /** Сценарий сработал намного позже срока: не выполняем, но объясняем, почему его не слышно. */
        private suspend fun missedRoutine(context: Context, c: AppContainer, id: String, text: String, late: Duration) {
            c.awaitReady()
            val title = text.removePrefix(Routine.SCHEDULE_PREFIX)
            val zone = ZoneId.systemDefault()
            val at = java.time.Instant.now().minus(late).atZone(zone).toLocalTime()
            Logger.w(TAG, "Сценарий пропущен: опоздал на " + delayText(late))
            SummaryDelivery.deliver(
                context, c, notificationId(id),
                title = "Сценарий: $title",
                text = "Пропущен: должен был сработать в " + RuFormat.time(at) + ", а телефон проснулся через " +
                    delayText(late) + ". Скажите «$title», чтобы выполнить сейчас.",
            )
        }

        private fun show(context: Context, id: String, text: String, recurring: Boolean, critical: Boolean = false) {
            val nid = notificationId(id)
            fun action(action: String, code: Int) = PendingIntent.getBroadcast(
                context, code,
                Intent(context, ReminderReceiver::class.java).setAction(action).setData(Uri.parse("nova://reminder/$id/$action")).putExtra(EXTRA_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(
                context, nid, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // Критичное: полный экран (звонок-будильник) — Android 14+ требует разрешения, иначе остаётся только
            // громкое уведомление, поэтому проверяем canUseFullScreenIntent() и подсказываем, что включить.
            val fullScreen = critical && canFullScreen(context)
            val fullScreenIntent = PendingIntent.getActivity(
                context, nid,
                Intent(context, AlarmActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_TEXT, text)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(context, if (fullScreen) Notifications.CHANNEL_CRITICAL else Notifications.CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_stat_nova)
                .setContentTitle(context.getString(R.string.reminder_title))
                .setContentText(text.lineSequence().first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(open)
                .addAction(0, context.getString(R.string.reminder_done), action(ACTION_DONE, 1))
                .addAction(0, context.getString(R.string.reminder_snooze), action(ACTION_SNOOZE, 2))
                // Разовое можно перенести на завтра; повторяющееся — на час (его следующий срок и так известен).
                .apply {
                    if (recurring) addAction(0, context.getString(R.string.reminder_hour), action(ACTION_SNOOZE_HOUR, 3))
                    else addAction(0, context.getString(R.string.reminder_tomorrow), action(ACTION_TOMORROW, 3))
                    if (fullScreen) {
                        setFullScreenIntent(fullScreenIntent, true)
                        setOngoing(true)
                    }
                }
                .build()
            Notifications.notifySafely(context, nid, notification)
            if (fullScreen) {
                // Сигнал повторяется, пока не нажали «Готово»: звук идёт через поток будильника.
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, ai.nova.app.media.RingService::class.java)
                            .putExtra(ai.nova.app.media.RingService.EXTRA_TITLE, context.getString(R.string.reminder_title))
                            .putExtra(ai.nova.app.media.RingService.EXTRA_TEXT, text.lineSequence().first())
                            .putExtra(ai.nova.app.media.RingService.EXTRA_LOUD, true),
                    )
                }
            } else if (critical) {
                // Полный экран запрещён пользователем — говорим прямо, а не делаем вид, что будильник сработал.
                fullScreenHint(context, id)
            }
        }
    }
}
