package ai.nova.app.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ai.nova.app.R

object Notifications {
    const val CHANNEL_REMINDERS = "reminders"
    const val CHANNEL_LISTENING = "listening"
    const val CHANNEL_SYSTEM = "system"
    const val CHANNEL_RESULTS = "results"
    /** Таймеры Нова и «найди телефон»: звук играет сам сервис, у канала — без звука. */
    const val CHANNEL_ALARMS = "alarms"
    /** Критичные напоминания: полный экран и звук будильника (звук играет RingService). */
    const val CHANNEL_CRITICAL = "critical"
    /** Радио и отсчёт таймеров. */
    const val CHANNEL_MEDIA = "media"
    /** Быстрый ввод из шторки. */
    const val CHANNEL_QUICK = "quick"
    /** Траты из уведомлений банков: Нова спрашивает, записать ли покупку. */
    const val CHANNEL_BANK = "bank"
    const val RING_ID = 1010
    /** Утренняя сводка. Раньше делила id 1010 с сигналом таймера: сигнал затирал сводку и убирал её при остановке. */
    const val BRIEF_ID = 1012
    const val QUICK_ID = 1013
    /** Банковские пуши: id уведомления о трате и о уже записанной трате. */
    const val BANK_BASE_ID = 400_000
    const val BANK_DONE_BASE_ID = 420_000
    const val EVENING_ID = 1014
    const val AUTO_BACKUP_ID = 1015
    const val WEEKLY_ID = 1016
    const val RADIO_ID = 1011
    const val TIMER_BASE_ID = 200_000
    const val GEO_BASE_ID = 1200
    const val RESULT_ID = 1005
    const val LISTENING_ID = 1001
    const val REACTIVATE_ID = 1002

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_reminders_desc)
                enableVibration(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_LISTENING, context.getString(R.string.channel_listening), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_listening_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARMS, "Таймеры и поиск телефона", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Сигнал таймера Нова и «Нова, где ты?»"
                setSound(null, null)
                enableVibration(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CRITICAL, "Критичные напоминания", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Включают экран и звонят, пока не нажато «Готово». Только для напоминаний, которые вы сами назвали критичными."
                // Содержимое скрыто на заблокированном экране: это личное (лекарства, здоровье).
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                enableVibration(true)
                setSound(null, null)
                setBypassDnd(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MEDIA, "Радио и отсчёт таймера", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_QUICK, "Быстрый ввод", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Поле «Что записать?» в шторке"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_BANK, "Траты из банковских уведомлений", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Нова предлагает записать покупку из пуша банка в расходы"
                // Покупки — личное: на заблокированном экране текст скрыт.
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SYSTEM, context.getString(R.string.channel_system), NotificationManager.IMPORTANCE_DEFAULT),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULTS, context.getString(R.string.result_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                // Содержимое на экране блокировки — по системной настройке «скрывать личное».
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * Выключенные в настройках Нова уведомления: траты из пушей банков, сводки, результаты и служебные сообщения.
     * Напоминания, будильники, таймеры и «Нова слушает» не трогаем — без них приложение не работает.
     */
    @Volatile var infoEnabled: Boolean = true

    /** Канал, который замолкает вместе с настройкой «Уведомления Нова». */
    private val INFO_CHANNELS = setOf(CHANNEL_RESULTS, CHANNEL_BANK, CHANNEL_SYSTEM)

    fun notifySafely(context: Context, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!infoEnabled && notification.channelId in INFO_CHANNELS) return
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
        }
    }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)

    /** Результат голосовой команды, выполненной на заблокированном экране или в фоне. */
    fun showResult(context: Context, text: String) {
        val open = android.app.PendingIntent.getActivity(
            context, RESULT_ID,
            android.content.Intent(context, ai.nova.app.ui.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Публичная версия для экрана блокировки, если пользователь скрывает личное содержимое.
        val public = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.result_hidden))
            .build()
        val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
            .build()
        notifySafely(context, RESULT_ID, n)
    }
}
