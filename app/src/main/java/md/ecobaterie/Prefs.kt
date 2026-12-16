package md.ecobaterie

import android.content.Context

/** Setările aplicației, salvate pe telefon. */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("eco_prefs", Context.MODE_PRIVATE)

    var alertEnabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, false)
        set(value) {
            sp.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    var alertThreshold: Int
        get() = sp.getInt(KEY_THRESHOLD, 80)
        set(value) {
            sp.edit().putInt(KEY_THRESHOLD, value).apply()
        }

    /** Dacă am trimis deja alerta în sesiunea curentă de încărcare. */
    var alertNotified: Boolean
        get() = sp.getBoolean(KEY_NOTIFIED, false)
        set(value) {
            sp.edit().putBoolean(KEY_NOTIFIED, value).apply()
        }

    /** Modul EcoBaterie activ. */
    var mode: PowerMode
        get() = PowerMode.entries.firstOrNull { it.name == sp.getString(KEY_MODE, null) } ?: PowerMode.NORMAL
        set(value) {
            sp.edit().putString(KEY_MODE, value.name).apply()
        }

    /** Dacă modul Ultra folosește ecranul de start minimalist. */
    var ultraHome: Boolean
        get() = sp.getBoolean(KEY_ULTRA_HOME, true)
        set(value) {
            sp.edit().putBoolean(KEY_ULTRA_HOME, value).apply()
        }

    /** Aplicațiile alese pentru ecranul Ultra; null = încă nealese (folosim telefonul și mesajele). */
    var ultraApps: Set<String>?
        get() = if (sp.contains(KEY_ULTRA_APPS)) sp.getStringSet(KEY_ULTRA_APPS, null)?.toSet() else null
        set(value) {
            if (value == null) sp.edit().remove(KEY_ULTRA_APPS).apply()
            else sp.edit().putStringSet(KEY_ULTRA_APPS, value.toSet()).apply()
        }

    /** Ultra automat când bateria ajunge la 40 °C. */
    var autoHeat: Boolean
        get() = sp.getBoolean(KEY_AUTO_HEAT, false)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_HEAT, value).apply()
        }

    /** True cât timp Ultra e pornit din cauza căldurii. */
    var heatActive: Boolean
        get() = sp.getBoolean(KEY_HEAT_ACTIVE, false)
        set(value) {
            sp.edit().putBoolean(KEY_HEAT_ACTIVE, value).apply()
        }

    /** Modul la care revenim după ce telefonul se răcește. */
    var heatPreviousMode: PowerMode
        get() = PowerMode.entries.firstOrNull { it.name == sp.getString(KEY_HEAT_PREV, null) } ?: PowerMode.NORMAL
        set(value) {
            sp.edit().putString(KEY_HEAT_PREV, value.name).apply()
        }

    /** Aplicațiile controlate automat (Restricționat / oprire forțată). */
    var controlledApps: Set<String>
        get() = sp.getStringSet(KEY_CONTROLLED, null)?.toSet() ?: emptySet()
        set(value) {
            sp.edit().putStringSet(KEY_CONTROLLED, value.toSet()).apply()
        }

    var autoRestrict: Boolean
        get() = sp.getBoolean(KEY_AUTO_RESTRICT, false)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_RESTRICT, value).apply()
        }

    var autoStop: Boolean
        get() = sp.getBoolean(KEY_AUTO_STOP, false)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_STOP, value).apply()
        }

    /** După câte secunde de la ieșire oprim aplicația. */
    var stopDelaySec: Int
        get() = sp.getInt(KEY_STOP_DELAY, 60)
        set(value) {
            sp.edit().putInt(KEY_STOP_DELAY, value).apply()
        }

    /** Butonul rotund „Force stop” de pe ecran. */
    var floatButton: Boolean
        get() = sp.getBoolean(KEY_FLOAT, false)
        set(value) {
            sp.edit().putBoolean(KEY_FLOAT, value).apply()
        }

    /** Poziția butonului (pixeli de pe ecran); -1 = poziția implicită. */
    var floatX: Int
        get() = sp.getInt(KEY_FLOAT_X, -1)
        set(value) {
            sp.edit().putInt(KEY_FLOAT_X, value).apply()
        }

    var floatY: Int
        get() = sp.getInt(KEY_FLOAT_Y, -1)
        set(value) {
            sp.edit().putInt(KEY_FLOAT_Y, value).apply()
        }

    private companion object {
        const val KEY_FLOAT = "float_button"
        const val KEY_FLOAT_X = "float_x"
        const val KEY_FLOAT_Y = "float_y"
        const val KEY_CONTROLLED = "controlled_apps"
        const val KEY_AUTO_RESTRICT = "auto_restrict"
        const val KEY_AUTO_STOP = "auto_stop"
        const val KEY_STOP_DELAY = "stop_delay_sec"
        const val KEY_AUTO_HEAT = "auto_heat"
        const val KEY_HEAT_ACTIVE = "heat_active"
        const val KEY_HEAT_PREV = "heat_prev_mode"
        const val KEY_ENABLED = "alert_enabled"
        const val KEY_THRESHOLD = "alert_threshold"
        const val KEY_NOTIFIED = "alert_notified"
        const val KEY_MODE = "power_mode"
        const val KEY_ULTRA_HOME = "ultra_home"
        const val KEY_ULTRA_APPS = "ultra_apps"
    }
}
