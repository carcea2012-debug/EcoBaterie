package md.ecobaterie

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

data class AppUsageItem(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
    val foregroundMs: Long,
)

data class UsageReport(val items: List<AppUsageItem>, val totalMs: Long)

/**
 * Timpul pe ecran al aplicațiilor. Consumul exact în mAh îl vede doar sistemul;
 * pentru aplicațiile obișnuite, timpul pe ecran e cel mai bun indicator disponibil.
 */
object AppUsage {
    // Valorile ACTIVITY_RESUMED / ACTIVITY_PAUSED (aceleași ca vechile MOVE_TO_FOREGROUND / BACKGROUND).
    private const val EVENT_RESUMED = 1
    private const val EVENT_PAUSED = 2

    fun hasAccess(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    @Suppress("DEPRECATION")
    fun load(context: Context, limit: Int = 15): UsageReport {
        val usm = context.getSystemService(UsageStatsManager::class.java)
            ?: return UsageReport(emptyList(), 0)
        val end = System.currentTimeMillis()
        val start = end - HistoryStore.DAY_MS

        val totals = HashMap<String, Long>()
        val openSince = HashMap<String, Long>()
        val events = usm.queryEvents(start, end)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            when (event.eventType) {
                EVENT_RESUMED -> if (!openSince.containsKey(pkg)) openSince[pkg] = event.timeStamp
                EVENT_PAUSED -> {
                    val since = openSince.remove(pkg)
                    if (since != null) totals[pkg] = (totals[pkg] ?: 0L) + (event.timeStamp - since)
                }
            }
        }
        // Aplicația aflată acum pe ecran
        for ((pkg, since) in openSince) totals[pkg] = (totals[pkg] ?: 0L) + (end - since)

        val pm = context.packageManager
        val launcher = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName

        val relevant = totals.filter { (pkg, ms) ->
            ms >= 60_000L && pkg != context.packageName && pkg != launcher
        }
        val items = relevant.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { (pkg, ms) ->
                val appInfo = try {
                    pm.getApplicationInfo(pkg, 0)
                } catch (e: PackageManager.NameNotFoundException) {
                    null
                }
                AppUsageItem(
                    packageName = pkg,
                    label = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: pkg,
                    icon = appInfo?.let {
                        runCatching { pm.getApplicationIcon(it).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                    },
                    foregroundMs = ms,
                )
            }
        return UsageReport(items, relevant.values.sum())
    }
}
