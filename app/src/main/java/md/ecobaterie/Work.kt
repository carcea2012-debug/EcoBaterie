package md.ecobaterie

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Notează nivelul bateriei la fiecare ~15 minute, pentru grafic și estimări. */
class HistoryWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        HistoryStore.record(applicationContext)
        return Result.success()
    }
}

/** Verifică dacă bateria a atins limita de încărcare. */
class ChargeCheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        HistoryStore.record(applicationContext)
        ChargeAlert.check(applicationContext)
        return Result.success()
    }
}

/**
 * Alerta „bateria a ajuns la X%”, fără serviciu care rulează permanent:
 *  - o sarcină periodică (15 min) rulează doar cât telefonul e la încărcat;
 *  - când nivelul se apropie de limită, se programează verificări mai dese (1–15 min).
 */
object ChargeAlert {
    private const val HISTORY = "history_periodic"
    private const val PERIODIC = "charge_periodic"
    private const val FOLLOW_UP = "charge_follow_up"

    /** Apelat la pornirea aplicației. KEEP = nu dublează sarcinile existente. */
    fun scheduleAll(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            HISTORY,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<HistoryWorker>(15, TimeUnit.MINUTES).build(),
        )
        if (Prefs(context).alertEnabled) schedulePeriodic(context)
    }

    fun enable(context: Context) {
        Prefs(context).alertEnabled = true
        schedulePeriodic(context)
        checkSoon(context, 0)
    }

    fun disable(context: Context) {
        Prefs(context).alertEnabled = false
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC)
        wm.cancelUniqueWork(FOLLOW_UP)
    }

    private fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<ChargeCheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun checkSoon(context: Context, delaySeconds: Long) {
        val request = OneTimeWorkRequestBuilder<ChargeCheckWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(FOLLOW_UP, ExistingWorkPolicy.REPLACE, request)
    }

    fun check(context: Context) {
        val prefs = Prefs(context)
        if (!prefs.alertEnabled) return
        val info = Battery.read(context) ?: return
        val threshold = prefs.alertThreshold

        if (info.level < threshold) {
            // Sub limită: alerta poate fi trimisă din nou la următoarea atingere a limitei.
            prefs.alertNotified = false
            if (info.isPlugged) {
                // ~45 s pentru fiecare procent rămas, între 1 și 15 minute.
                val delay = ((threshold - info.level) * 45L).coerceIn(60L, 15 * 60L)
                checkSoon(context, delay)
            }
        } else if (info.isPlugged && !prefs.alertNotified) {
            prefs.alertNotified = true
            Notifications.chargeReached(context, info.level, threshold)
        }
    }
}

object Notifications {
    private const val CHANNEL_CHARGE = "charge_alert"
    private const val ID_CHARGE = 1001

    fun createChannels(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_CHARGE,
            "Alertă de încărcare",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Te anunță când bateria atinge limita de încărcare aleasă"
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")
    fun chargeReached(context: Context, level: Int, threshold: Int) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        createChannels(context)

        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_CHARGE)
            .setSmallIcon(R.drawable.ic_stat_battery)
            .setContentTitle("Bateria a ajuns la $level%")
            .setContentText("Poți scoate încărcătorul. Limita ta: $threshold%.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(ID_CHARGE, notification)
        } catch (e: SecurityException) {
            // Permisiunea pentru notificări a fost retrasă între timp.
        }
    }
}
