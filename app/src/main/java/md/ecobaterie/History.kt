package md.ecobaterie

import android.content.Context
import java.io.File

data class HistoryPoint(val time: Long, val level: Int, val plugged: Boolean)

/** Istoricul nivelului bateriei, păstrat 7 zile într-un fișier CSV mic. */
object HistoryStore {
    const val DAY_MS = 24L * 60 * 60 * 1000
    /** Golurile mai mari de atât nu sunt unite pe grafic și nu intră în calcule. */
    const val MAX_GAP_MS = 3L * 60 * 60 * 1000

    private const val FILE_NAME = "history.csv"
    private const val KEEP_MS = 7 * DAY_MS
    private val lock = Any()

    fun record(context: Context) {
        val info = Battery.read(context) ?: return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val dir = context.applicationContext.filesDir
            val file = File(dir, FILE_NAME)
            val points = read(file).filter { it.time >= now - KEEP_MS }
            val last = points.lastOrNull()
            if (last != null && now - last.time < 5 * 60_000L &&
                last.level == info.level && last.plugged == info.isPlugged
            ) return
            val all = points + HistoryPoint(now, info.level, info.isPlugged)
            val text = all.joinToString("\n") { "${it.time},${it.level},${if (it.plugged) 1 else 0}" }
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }

    fun load(context: Context): List<HistoryPoint> = synchronized(lock) {
        read(File(context.applicationContext.filesDir, FILE_NAME))
    }

    private fun read(file: File): List<HistoryPoint> {
        if (!file.exists()) return emptyList()
        return file.readLines().mapNotNull { line ->
            val parts = line.split(',')
            val time = parts.getOrNull(0)?.toLongOrNull()
            val level = parts.getOrNull(1)?.toIntOrNull()
            if (time == null || level == null) null
            else HistoryPoint(time, level, parts.getOrNull(2) == "1")
        }.sortedBy { it.time }
    }

    /**
     * Descărcarea medie (% pe oră) în ultimele 24 de ore, doar din perioadele pe baterie.
     * Întoarce null dacă avem mai puțin de o oră de date.
     */
    fun dischargeRatePerHour(points: List<HistoryPoint>, now: Long = System.currentTimeMillis()): Double? {
        val recent = points.filter { it.time >= now - DAY_MS }
        var drop = 0.0
        var ms = 0L
        for (i in 1 until recent.size) {
            val a = recent[i - 1]
            val b = recent[i]
            val gap = b.time - a.time
            if (gap <= 0 || gap > MAX_GAP_MS) continue
            if (a.plugged || b.plugged || b.level > a.level) continue
            drop += (a.level - b.level).toDouble()
            ms += gap
        }
        if (ms < 60 * 60_000L) return null
        return drop / (ms / 3_600_000.0)
    }
}
