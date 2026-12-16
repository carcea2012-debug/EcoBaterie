package md.ecobaterie

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display

enum class PowerMode(val title: String, val tagline: String) {
    NORMAL("Normal", "Setările tale obișnuite"),
    ECO("Economic", "Mai multă autonomie, aproape fără să simți diferența"),
    ULTRA("Ultra", "Autonomie maximă: doar esențialul"),
}

enum class SettingsTable { SYSTEM, SECURE, GLOBAL }

/** O setare de sistem pe care modurile o schimbă. */
class Tweak(
    /** Numele afișat în rezultate; gol = setare ajutătoare, neafișată. */
    val label: String,
    val table: SettingsTable,
    val key: String,
    val eco: String?,
    val ultra: String?,
    /** true = necesită permisiunea avansată (WRITE_SECURE_SETTINGS, acordată o dată prin ADB). */
    val advanced: Boolean,
    val ecoText: String? = null,
    val ultraText: String? = null,
    val applicable: (Context) -> Boolean = { true },
    val reader: ((Context) -> String?)? = null,
    /** Valoarea pusă înapoi dacă originalul nu poate fi citit. null = nu atingem setarea. */
    val fallback: (Context) -> String? = { null },
) {
    val id: String get() = "${table.name}:$key"

    fun target(mode: PowerMode): String? = when (mode) {
        PowerMode.NORMAL -> null
        PowerMode.ECO -> eco
        PowerMode.ULTRA -> ultra
    }

    fun text(mode: PowerMode): String? = when (mode) {
        PowerMode.NORMAL -> null
        PowerMode.ECO -> ecoText
        PowerMode.ULTRA -> ultraText
    }
}

data class ApplyResult(
    val mode: PowerMode,
    val applied: List<String>,
    val restored: Int,
    val needsAdvanced: List<String>,
    val failed: List<String>,
)

/**
 * Modurile EcoBaterie, independente de cele ale producătorului.
 * Înainte de prima modificare a unei setări îi salvăm valoarea originală;
 * modul Normal le pune pe toate înapoi.
 */
object PowerModes {
    private val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private fun maxRefreshRate(context: Context): Float {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return 60f
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return 60f
        return display.supportedModes.maxOfOrNull { it.refreshRate } ?: 60f
    }

    private fun hasHighRefresh(context: Context): Boolean = maxRefreshRate(context) > 61f

    val tweaks: List<Tweak> = listOf(
        Tweak(
            label = "", table = SettingsTable.SYSTEM, key = Settings.System.SCREEN_BRIGHTNESS_MODE,
            eco = "0", ultra = "0", advanced = false, fallback = { "1" },
        ),
        Tweak(
            label = "Luminozitate redusă", table = SettingsTable.SYSTEM, key = Settings.System.SCREEN_BRIGHTNESS,
            eco = "102", ultra = "38", advanced = false,
            ecoText = "Luminozitate 40%", ultraText = "Luminozitate 15%", fallback = { "128" },
        ),
        Tweak(
            label = "Stingere rapidă a ecranului", table = SettingsTable.SYSTEM, key = Settings.System.SCREEN_OFF_TIMEOUT,
            eco = "30000", ultra = "15000", advanced = false,
            ecoText = "Ecranul se stinge după 30 s", ultraText = "Ecranul se stinge după 15 s", fallback = { "60000" },
        ),
        Tweak(
            label = "Rotire automată oprită", table = SettingsTable.SYSTEM, key = Settings.System.ACCELEROMETER_ROTATION,
            eco = "0", ultra = "0", advanced = false,
            ecoText = "Rotire automată oprită", ultraText = "Rotire automată oprită", fallback = { "1" },
        ),
        Tweak(
            label = "Vibrații la atingere oprite", table = SettingsTable.SYSTEM, key = Settings.System.HAPTIC_FEEDBACK_ENABLED,
            eco = null, ultra = "0", advanced = false,
            ultraText = "Vibrații la atingere oprite", fallback = { "1" },
        ),
        Tweak(
            label = "Sunete la atingere oprite", table = SettingsTable.SYSTEM, key = Settings.System.SOUND_EFFECTS_ENABLED,
            eco = null, ultra = "0", advanced = false,
            ultraText = "Sunete la atingere oprite", fallback = { "1" },
        ),
        Tweak(
            label = "Economisirea de sistem", table = SettingsTable.GLOBAL, key = "low_power",
            eco = "1", ultra = "1", advanced = true,
            ecoText = "Economisirea de sistem pornită (limitează aplicațiile din fundal)",
            ultraText = "Economisirea de sistem pornită (limitează aplicațiile din fundal)",
            reader = { c -> if (c.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) "1" else "0" },
            fallback = { "0" },
        ),
        Tweak(
            label = "Animații", table = SettingsTable.GLOBAL, key = Settings.Global.WINDOW_ANIMATION_SCALE,
            eco = "0.5", ultra = "0", advanced = true,
            ecoText = "Animații reduse la jumătate", ultraText = "Animații oprite", fallback = { "1" },
        ),
        Tweak(
            label = "", table = SettingsTable.GLOBAL, key = Settings.Global.TRANSITION_ANIMATION_SCALE,
            eco = "0.5", ultra = "0", advanced = true, fallback = { "1" },
        ),
        Tweak(
            label = "", table = SettingsTable.GLOBAL, key = Settings.Global.ANIMATOR_DURATION_SCALE,
            eco = "0.5", ultra = "0", advanced = true, fallback = { "1" },
        ),
        Tweak(
            label = "Ecran alb-negru", table = SettingsTable.SECURE, key = "accessibility_display_daltonizer_enabled",
            eco = null, ultra = "1", advanced = true,
            ultraText = "Ecran alb-negru", fallback = { "0" },
        ),
        Tweak(
            label = "", table = SettingsTable.SECURE, key = "accessibility_display_daltonizer",
            eco = null, ultra = "0", advanced = true, fallback = { "12" },
        ),
        Tweak(
            label = "Ecran la 60 Hz", table = SettingsTable.SYSTEM, key = "peak_refresh_rate",
            eco = "60", ultra = "60", advanced = true,
            ecoText = "Ecran la 60 Hz", ultraText = "Ecran la 60 Hz",
            applicable = { hasHighRefresh(it) },
            fallback = { maxRefreshRate(it).toString() },
        ),
        Tweak(
            label = "Ecran la 60 Hz", table = SettingsTable.SECURE, key = "refresh_rate_mode",
            eco = "0", ultra = "0", advanced = true,
            applicable = { isSamsung && hasHighRefresh(it) },
        ),
        Tweak(
            label = "Always On Display oprit", table = SettingsTable.SYSTEM, key = "aod_mode",
            eco = "0", ultra = "0", advanced = true,
            ecoText = "Always On Display oprit", ultraText = "Always On Display oprit",
            applicable = { isSamsung },
        ),
    )

    fun hasSystemWrite(context: Context): Boolean = Settings.System.canWrite(context)

    fun hasAdvanced(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Ce schimbă un mod: (text, necesită permisiunea avansată). */
    fun describe(context: Context, mode: PowerMode): List<Pair<String, Boolean>> =
        tweaks.filter { it.applicable(context) }.mapNotNull { t -> t.text(mode)?.let { it to t.advanced } }

    fun apply(context: Context, mode: PowerMode): ApplyResult {
        val ctx = context.applicationContext
        val backup = ctx.getSharedPreferences("mode_backup", Context.MODE_PRIVATE)
        val applied = mutableListOf<String>()
        val needsAdvanced = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var restored = 0

        // La revenire, punem înapoi în ordine inversă (ex.: luminozitatea înainte de modul automat).
        val order = if (mode == PowerMode.NORMAL) tweaks.asReversed() else tweaks
        for (t in order) {
            if (!t.applicable(ctx)) continue
            val target = t.target(mode)
            val saved = backup.getString(t.id, null)

            if (target == null) {
                // Setarea nu face parte din modul ales: dacă am schimbat-o, punem înapoi valoarea ta.
                if (saved != null && allowed(ctx, t) && write(ctx, t, saved)) {
                    backup.edit().remove(t.id).apply()
                    restored++
                }
                continue
            }
            if (!allowed(ctx, t)) {
                if (t.advanced) needsAdvanced += t.label else failed += t.label
                continue
            }
            if (saved == null) {
                val original = read(ctx, t) ?: t.fallback(ctx)
                if (original == null) {
                    failed += t.label
                    continue
                }
                backup.edit().putString(t.id, original).apply()
            }
            if (write(ctx, t, target)) applied += t.label else failed += t.label
        }

        Prefs(ctx).mode = mode
        // În Ultra oprim imediat și aplicațiile controlate, dar doar invizibil (Shizuku),
        // ca să nu apară pagini de Setări peste ce faci (ex. Ultra automat la căldură).
        if (mode == PowerMode.ULTRA) AppControl.stopAllNow(ctx, allowClicks = false)
        return ApplyResult(mode, applied.clean(), restored, needsAdvanced.clean(), failed.clean())
    }

    private fun List<String>.clean(): List<String> = filter { it.isNotBlank() }.distinct()

    private fun allowed(context: Context, t: Tweak): Boolean =
        if (t.advanced) hasAdvanced(context) else hasSystemWrite(context)

    private fun read(context: Context, t: Tweak): String? = try {
        t.reader?.invoke(context) ?: when (t.table) {
            SettingsTable.SYSTEM -> Settings.System.getString(context.contentResolver, t.key)
            SettingsTable.SECURE -> Settings.Secure.getString(context.contentResolver, t.key)
            SettingsTable.GLOBAL -> Settings.Global.getString(context.contentResolver, t.key)
        }
    } catch (e: Exception) {
        null
    }

    private fun write(context: Context, t: Tweak, value: String): Boolean = try {
        when (t.table) {
            SettingsTable.SYSTEM -> Settings.System.putString(context.contentResolver, t.key, value)
            SettingsTable.SECURE -> Settings.Secure.putString(context.contentResolver, t.key, value)
            SettingsTable.GLOBAL -> Settings.Global.putString(context.contentResolver, t.key, value)
        }
    } catch (e: Exception) {
        false
    }
}
