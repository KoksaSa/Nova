package ai.nova.app.voice

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import ai.nova.app.ui.MainActivity
import kotlin.system.exitProcess

/**
 * Перезапуск приложения ради смены словаря произношения: espeak внутри sherpa-onnx инициализируется
 * один раз на процесс, и голос другого семейства заговорит только в новом. Главный экран открывается
 * снова через будильник системы — так процесс можно честно завершить, не оставляя «зависшего» окна.
 */
object AppRestart {
    fun restart(context: Context) {
        val app = context.applicationContext
        val open = PendingIntent.getActivity(
            app, 0,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        app.getSystemService(AlarmManager::class.java)?.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 400, open)
        exitProcess(0)
    }
}
