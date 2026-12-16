package md.ecobaterie

import java.util.Locale

private val RO: Locale = Locale.forLanguageTag("ro-RO")

fun fmt1(x: Number): String = String.format(RO, "%.1f", x.toDouble())

fun fmt2(x: Number): String = String.format(RO, "%.2f", x.toDouble())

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
