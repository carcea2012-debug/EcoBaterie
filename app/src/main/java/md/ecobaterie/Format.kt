package md.ecobaterie

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RO: Locale = Locale.forLanguageTag("ro-RO")

fun fmt1(x: Number): String = String.format(RO, "%.1f", x.toDouble())

fun fmt2(x: Number): String = String.format(RO, "%.2f", x.toDouble())

fun formatClock(ms: Long): String = SimpleDateFormat("HH:mm", RO).format(Date(ms))

fun formatDay(ms: Long): String =
    SimpleDateFormat("EEEE, d MMMM", RO).format(Date(ms)).replaceFirstChar { it.titlecase(RO) }

/** „o setare”, „5 setări”, „20 de setări” */
fun settingsCount(n: Int): String = when {
    n == 1 -> "o setare"
    n % 100 in 0..19 -> "$n setări"
    else -> "$n de setări"
}

fun formatDuration(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 && m > 0 -> "$h h $m min"
        h > 0 -> "$h h"
        m > 0 -> "$m min"
        else -> "sub 1 min"
    }
}
