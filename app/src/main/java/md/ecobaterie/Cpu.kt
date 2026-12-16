package md.ecobaterie

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

/**
 * O măsurătoare a procesorului.
 * [tempC] temperatura procesorului (null dacă telefonul nu o dă aplicațiilor),
 * [loadPct] cât de tare lucrează procesorul (după frecvențe, 0–100),
 * [thermalPct] nivelul termic dat de Android (100 = limita la care telefonul încetinește),
 * [status] starea termică Android (0 = normal … 6 = oprire).
 */
data class CpuSample(
    val time: Long,
    val tempC: Float?,
    val loadPct: Int?,
    val thermalPct: Int?,
    val status: Int?,
)

object CpuMonitor {
    private val cpuZone = Regex("(?i)(cpu|tsens|soc|cluster|little|big|mid|prime|core|exynos|mtktscpu|^ap$|ap_)")
    private val notCpu = Regex("(?i)(batt|charg|pa_|pa-|modem|xo|usb|skin|wifi|wlan|gpu|camera|flash|bms|pmic|sdm_?therm)")

    /** Zonele termice ale procesorului pe care telefonul ne lasă să le citim (căutate o singură dată). */
    private val zones: List<File> by lazy { findCpuZones() }
    private val cores: List<Pair<File, Long>> by lazy { findCores() }

    @Volatile private var lastHeadroomAt = 0L
    @Volatile private var lastHeadroom: Float? = null

    /** True dacă telefonul permite citirea temperaturii exacte a procesorului. */
    val hasTemperature: Boolean get() = zones.isNotEmpty()

    fun sample(context: Context): CpuSample {
        val (status, thermal) = readThermal(context)
        return CpuSample(
            time = System.currentTimeMillis(),
            tempC = readTemp(),
            loadPct = readLoad(),
            thermalPct = thermal,
            status = status,
        )
    }

    private fun readText(file: File): String? = try {
        file.readText().trim()
    } catch (e: Exception) {
        null
    }

    private fun normalize(raw: Float): Float? {
        val c = when {
            raw > 1000f -> raw / 1000f // milligrade
            raw > 200f -> raw / 10f // zecimi de grad
            else -> raw
        }
        return if (c in 15f..125f) c else null
    }

    private fun findCpuZones(): List<File> {
        val result = mutableListOf<File>()
        for (i in 0 until 80) {
            val dir = File("/sys/class/thermal/thermal_zone$i")
            val type = readText(File(dir, "type")) ?: continue
            if (!cpuZone.containsMatchIn(type) || notCpu.containsMatchIn(type)) continue
            val temp = readText(File(dir, "temp"))?.toFloatOrNull() ?: continue
            if (normalize(temp) != null) result += File(dir, "temp")
        }
        return result
    }

    /** Cea mai mare temperatură dintre zonele procesorului. */
    fun readTemp(): Float? =
        zones.mapNotNull { readText(it)?.toFloatOrNull()?.let { v -> normalize(v) } }.maxOrNull()

    private fun findCores(): List<Pair<File, Long>> {
        val result = mutableListOf<Pair<File, Long>>()
        for (i in 0 until 16) {
            val dir = File("/sys/devices/system/cpu/cpu$i/cpufreq")
            val max = (readText(File(dir, "cpuinfo_max_freq")) ?: readText(File(dir, "scaling_max_freq")))
                ?.toLongOrNull() ?: continue
            val cur = File(dir, "scaling_cur_freq")
            if (max > 0 && readText(cur)?.toLongOrNull() != null) result += cur to max
        }
        return result
    }

    /** Încărcarea aproximativă: frecvența curentă față de maximă, în medie pe nuclee. */
    fun readLoad(): Int? {
        val ratios = cores.mapNotNull { (cur, max) ->
            readText(cur)?.toLongOrNull()?.let { (it.toFloat() / max).coerceIn(0f, 1f) }
        }
        if (ratios.isEmpty()) return null
        return (ratios.average() * 100).toInt()
    }

    /**
     * Starea termică și nivelul termic oficial Android. Nivelul se cere cel mult o dată
     * la 10 secunde (altfel Android răspunde cu NaN).
     */
    private fun readThermal(context: Context): Pair<Int?, Int?> {
        val pm = context.getSystemService(PowerManager::class.java) ?: return null to null
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pm.currentThermalStatus else null
        var headroom: Float? = lastHeadroom
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            SystemClock.elapsedRealtime() - lastHeadroomAt >= 10_000L
        ) {
            lastHeadroomAt = SystemClock.elapsedRealtime()
            val value = try {
                pm.getThermalHeadroom(0)
            } catch (e: Exception) {
                Float.NaN
            }
            headroom = if (value.isNaN()) lastHeadroom else value
            lastHeadroom = headroom
        }
        return status to headroom?.let { (it * 100).toInt().coerceIn(0, 150) }
    }

    fun statusText(status: Int?): String = when (status) {
        null -> "–"
        0 -> "Normală"
        1 -> "Ușor caldă"
        2 -> "Caldă"
        3 -> "Fierbinte"
        4 -> "Critică"
        5 -> "Urgență"
        else -> "Oprire"
    }
}

/**
 * Măsurătorile din ultimele 15 minute, păstrate cât trăiește aplicația (nu doar cât e deschis ecranul).
 * Le adaugă și ecranul Procesor, și serviciul de auto-click din fundal.
 */
object CpuLive {
    private const val KEEP_MS = 15 * 60_000L
    private val samples = ArrayList<CpuSample>()

    fun add(sample: CpuSample) {
        synchronized(samples) {
            samples.add(sample)
            val cutoff = sample.time - KEEP_MS
            samples.removeAll { it.time < cutoff }
        }
    }

    fun snapshot(): List<CpuSample> = synchronized(samples) { samples.sortedBy { it.time } }
}

/** Istoricul procesorului, păstrat 3 zile într-un fișier CSV mic. */
object CpuHistory {
    private const val FILE_NAME = "cpu.csv"
    private const val KEEP_MS = 3L * 24 * 60 * 60 * 1000
    private val lock = Any()

    /** Măsoară acum și salvează (din lucrările de fundal). */
    fun record(context: Context) = append(context, CpuMonitor.sample(context))

    fun append(context: Context, sample: CpuSample) {
        if (sample.tempC == null && sample.loadPct == null && sample.thermalPct == null) return
        synchronized(lock) {
            val dir = context.applicationContext.filesDir
            val file = File(dir, FILE_NAME)
            val kept = read(file).filter { it.time >= sample.time - KEEP_MS }
            val last = kept.lastOrNull()
            if (last != null && sample.time - last.time < 25_000L) return // cel mult o dată la ~30 s
            val all = kept + sample
            val text = all.joinToString("\n") { s ->
                listOf(
                    s.time,
                    s.tempC?.let { (it * 10).toInt() } ?: -1,
                    s.loadPct ?: -1,
                    s.thermalPct ?: -1,
                    s.status ?: -1,
                ).joinToString(",")
            }
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }

    fun load(context: Context): List<CpuSample> = synchronized(lock) {
        read(File(context.applicationContext.filesDir, FILE_NAME))
    }

    private fun read(file: File): List<CpuSample> {
        if (!file.exists()) return emptyList()
        return file.readLines().mapNotNull { line ->
            val p = line.split(',')
            val time = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            fun num(i: Int): Int? = p.getOrNull(i)?.toIntOrNull()?.takeIf { it >= 0 }
            CpuSample(
                time = time,
                tempC = num(1)?.let { it / 10f },
                loadPct = num(2),
                thermalPct = num(3),
                status = num(4),
            )
        }.sortedBy { it.time }
    }
}
