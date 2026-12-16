package md.ecobaterie

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

/** Luminozitatea și stingerea ecranului (necesită permisiunea „Modificare setări sistem”). */
object ScreenSettings {
    fun canWrite(context: Context): Boolean = Settings.System.canWrite(context)

    fun requestWriteIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))

    fun isAutoBrightness(context: Context): Boolean =
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    /** 0–255 */
    fun brightness(context: Context): Int =
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)

    fun setAutoBrightness(context: Context, auto: Boolean) = safeWrite(context) {
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
        )
    }

    fun setBrightness(context: Context, value: Int) = safeWrite(context) {
        val cr = context.contentResolver
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value.coerceIn(1, 255))
    }

    fun screenTimeout(context: Context): Int =
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 60_000)

    fun setScreenTimeout(context: Context, ms: Int) = safeWrite(context) {
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
    }

    private inline fun safeWrite(context: Context, block: () -> Unit) {
        if (!canWrite(context)) return
        try {
            block()
        } catch (e: Exception) {
            // Unii producători blochează anumite valori.
        }
    }
}

data class Shortcut(val title: String, val subtitle: String, val intent: () -> Intent)

/** Scurtături spre setările de sistem care contează pentru baterie. */
object Shortcuts {
    val all: List<Shortcut> = listOf(
        Shortcut("Economisire baterie", "Modul de sistem") {
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        },
        Shortcut("Consum detaliat", "Statistica sistemului") {
            Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
        },
        Shortcut("Wi-Fi", "Pornește / oprește") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI)
            else Intent(Settings.ACTION_WIFI_SETTINGS)
        },
        Shortcut("Internet", "Date mobile, mod avion") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            else Intent(Settings.ACTION_WIRELESS_SETTINGS)
        },
        Shortcut("Bluetooth", "Pornește / oprește") {
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        },
        Shortcut("Locație", "GPS și permisiuni") {
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        },
        Shortcut("Afișaj", "Temă întunecată") {
            Intent(Settings.ACTION_DISPLAY_SETTINGS)
        },
        Shortcut("Optimizare baterie", "Restricții pe aplicații") {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        },
    )

    fun openScreen(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            fallback(context)
        } catch (e: SecurityException) {
            fallback(context)
        }
    }

    /** Lista „Deep sleeping apps” de la Samsung (comanda oficială Samsung), altfel pagina Baterie. */
    fun openDeepSleeping(context: Context) {
        val samsung = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
            .setPackage("com.samsung.android.lool")
            .putExtra("activity_type", 1)
        try {
            context.startActivity(samsung)
        } catch (e: Exception) {
            Toast.makeText(
                context,
                "Nu găsesc lista direct. Caută: Battery → Background usage limits → Deep sleeping apps.",
                Toast.LENGTH_LONG,
            ).show()
            openScreen(context, Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
        }
    }

    fun openAppDetails(context: Context, packageName: String) {
        openScreen(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun fallback(context: Context) {
        Toast.makeText(context, "Ecranul nu există pe acest telefon. Am deschis Setările.", Toast.LENGTH_SHORT).show()
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (e: Exception) {
            // nimic de făcut
        }
    }
}
