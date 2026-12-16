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

    private companion object {
        const val KEY_ENABLED = "alert_enabled"
        const val KEY_THRESHOLD = "alert_threshold"
        const val KEY_NOTIFIED = "alert_notified"
    }
}
