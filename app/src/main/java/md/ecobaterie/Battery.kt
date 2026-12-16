package md.ecobaterie

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/** Starea bateriei la un moment dat. */
data class BatteryInfo(
    val level: Int,
    val status: Int,
    val plugged: Int,
    val health: Int,
    val temperatureC: Float,
    val voltageMv: Int,
    val technology: String?,
) {
    val isPlugged: Boolean get() = plugged != 0
    val isCharging: Boolean get() = status == BatteryManager.BATTERY_STATUS_CHARGING
    val isFull: Boolean get() = status == BatteryManager.BATTERY_STATUS_FULL

    /** Unele telefoane raportează tensiunea în volți, altele în milivolți. */
    val volts: Float get() = if (voltageMv > 100) voltageMv / 1000f else voltageMv.toFloat()

    val statusText: String
        get() = when {
            isFull && isPlugged -> "Încărcată complet"
            isCharging -> "Se încarcă$sourceSuffix"
            isPlugged -> "Conectată, nu se încarcă"
            else -> "Pe baterie"
        }

    private val sourceSuffix: String
        get() = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> " (priză)"
            BatteryManager.BATTERY_PLUGGED_USB -> " (USB)"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> " (wireless)"
            else -> ""
        }

    val healthText: String
        get() = when (health) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Bună"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Supraîncălzită"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Defectă"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Supratensiune"
            BatteryManager.BATTERY_HEALTH_COLD -> "Prea rece"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Eroare"
            else -> "Necunoscută"
        }
}

object Battery {

    /** Citește starea curentă din broadcast-ul „sticky” ACTION_BATTERY_CHANGED. */
    fun read(context: Context): BatteryInfo? {
        val intent = context.applicationContext
            .registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        return fromIntent(intent)
    }

    fun fromIntent(intent: Intent): BatteryInfo {
        val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val level = if (rawLevel >= 0 && scale > 0) (rawLevel * 100f / scale).roundToInt() else 0
        return BatteryInfo(
            level = level.coerceIn(0, 100),
            status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN),
            temperatureC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f,
            voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
        )
    }

    /** Timpul estimat de sistem până la încărcarea completă (ms), sau null dacă nu e cunoscut. */
    fun chargeTimeRemaining(context: Context): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val manager = context.getSystemService(BatteryManager::class.java) ?: return null
        val ms = manager.computeChargeTimeRemaining()
        return if (ms > 0) ms else null
    }
}

/** Starea bateriei, actualizată live cât timp ecranul e vizibil. */
@Composable
fun rememberBatteryInfo(): BatteryInfo? {
    val context = LocalContext.current
    var info by remember { mutableStateOf(Battery.read(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                info = Battery.fromIntent(intent)
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return info
}
