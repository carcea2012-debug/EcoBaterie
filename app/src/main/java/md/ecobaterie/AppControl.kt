package md.ecobaterie

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

enum class ControlMethod { AUTO_CLICK, NONE }

/** Restricted automat și oprire forțată pentru aplicațiile alese, prin auto-click. */
object AppControl {
    private val validPackage = Regex("^[A-Za-z0-9_.]+$")

    fun method(): ControlMethod =
        if (ClickService.instance != null) ControlMethod.AUTO_CLICK else ControlMethod.NONE

    /** Oprește forțat o aplicație: sarcina intră la coadă și se face cât ecranul e deblocat. */
    fun forceStop(packageName: String): Boolean =
        validPackage.matches(packageName) &&
            ClickService.instance?.enqueue(ClickTask.ForceStop(packageName)) == true

    /** true = „Restricted” în pagina Battery a aplicației; false = „Optimized”. */
    fun setRestricted(packageName: String, restricted: Boolean): Boolean =
        validPackage.matches(packageName) &&
            ClickService.instance?.enqueue(ClickTask.Battery(packageName, restricted)) == true

    /** Aplicații pe care nu le atingem niciodată. */
    fun protectedPackages(context: Context): Set<String> {
        val result = hashSetOf(context.packageName, "com.android.systemui", "com.android.settings")
        result += UltraHome.defaultApps(context)
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName?.let { result += it }
        return result
    }

    fun targets(context: Context): Set<String> = Prefs(context).controlledApps - protectedPackages(context)

    /** Întoarce câte aplicații au fost schimbate cu succes. */
    fun applyRestrictions(packages: Collection<String>, restricted: Boolean): Int =
        packages.count { setRestricted(it, restricted) }

    fun stopAllNow(context: Context): Int =
        if (method() == ControlMethod.NONE) 0 else targets(context).count { forceStop(it) }

    /** Pornește sau oprește serviciul de oprire automată, după setare. */
    fun updateGuard(context: Context) {
        val intent = Intent(context, AppGuardService::class.java)
        if (Prefs(context).autoStop) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // Pornirea din fundal poate fi refuzată; repornește la următoarea deschidere a aplicației.
            }
        } else {
            context.stopService(intent)
        }
    }
}

/**
 * Urmărește ce aplicație e pe ecran (din statistica de utilizare) și oprește forțat
 * aplicațiile controlate după ce ieși din ele. Verifică doar cât ecranul e aprins;
 * la stingerea ecranului oprește imediat tot ce ai folosit.
 */
class AppGuardService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val leftAt = HashMap<String, Long>()
    private var current: String? = null
    private var lastQuery = 0L
    private var lastEventTime = 0L
    private var screenOn = true
    private var receiverRegistered = false
    private var cachedTargets: Set<String> = emptySet()
    private var cachedAt = 0L

    private val poll = object : Runnable {
        override fun run() {
            scan()
            stopDue(screenOff = false)
            if (screenOn) handler.postDelayed(this, POLL_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    handler.removeCallbacks(poll)
                    scan()
                    stopDue(screenOff = true)
                }
                Intent.ACTION_SCREEN_ON -> if (!screenOn) {
                    screenOn = true
                    handler.removeCallbacks(poll)
                    handler.post(poll)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        lastQuery = System.currentTimeMillis() - 60_000L
        handler.post(poll)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Prefs(this).autoStop) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) unregisterReceiver(screenReceiver)
        worker.shutdown()
        super.onDestroy()
    }

    private fun startInForeground() {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Control automat al aplicațiilor", NotificationManager.IMPORTANCE_MIN)
            )
            val open = PendingIntent.getActivity(
                this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_battery)
                .setContentTitle("Control automat activ")
                .setContentText("Opresc aplicațiile alese după ce ieși din ele.")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setContentIntent(open)
                .build()
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            // Dacă sistemul refuză, serviciul se oprește singur.
        }
    }

    private fun targets(): Set<String> {
        val now = System.currentTimeMillis()
        if (now - cachedAt > 30_000L) {
            cachedTargets = AppControl.targets(this)
            cachedAt = now
        }
        return cachedTargets
    }

    /** Citește ce aplicații au venit pe ecran de la ultima verificare. */
    private fun scan() {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val events = try {
            usm.queryEvents(lastQuery - 5_000L, now)
        } catch (e: Exception) {
            return
        }
        lastQuery = now
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != EVENT_RESUMED || event.timeStamp <= lastEventTime) continue
            lastEventTime = event.timeStamp
            val pkg = event.packageName ?: continue
            // Setările deschise de auto-click și EcoBaterie însăși nu înseamnă că ai ieșit din aplicație.
            if (pkg == "com.android.settings" || pkg == packageName) continue
            if (pkg == current) continue
            current?.let { leftAt[it] = event.timeStamp }
            current = pkg
            leftAt.remove(pkg)
        }
    }

    private fun stopDue(screenOff: Boolean) {
        val prefs = Prefs(this)
        if (!prefs.autoStop) {
            leftAt.clear()
            return
        }
        // Auto-click-ul nu poate apăsa cu ecranul stins; nu adunăm opriri care ar apărea la deblocare.
        if (screenOff && AppControl.method() == ControlMethod.AUTO_CLICK) return
        val targets = targets()
        val now = System.currentTimeMillis()
        val delayMs = prefs.stopDelaySec * 1000L
        val due = mutableListOf<String>()
        val iterator = leftAt.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in targets) {
                iterator.remove()
            } else if (screenOff || now - entry.value >= delayMs) {
                due += entry.key
                iterator.remove()
            }
        }
        if (screenOff) {
            current?.let { if (it in targets) due += it }
            current = null
        }
        if (due.isNotEmpty()) {
            worker.execute { due.forEach { AppControl.forceStop(it) } }
        }
    }

    private companion object {
        const val CHANNEL = "app_guard"
        const val NOTIFICATION_ID = 2001
        const val POLL_MS = 5_000L
        const val EVENT_RESUMED = 1 // UsageEvents.Event.ACTIVITY_RESUMED
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            AppControl.updateGuard(context)
        }
    }
}
