@file:OptIn(ExperimentalMaterial3Api::class)

package md.ecobaterie

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val LIVE_SPAN_MS = 5 * 60_000L
private const val LIVE_POINTS = 160
private val TEMP_COLOR = Color(0xFFE53935)

/** Procesorul: temperatura, cât de tare lucrează și graficul în timp (acum / 24 h). */
@Composable
fun CpuCard() {
    val context = LocalContext.current
    var live by remember { mutableStateOf(CpuLive.snapshot()) }
    var history by remember { mutableStateOf(listOf<CpuSample>()) }
    var range by rememberSaveable { mutableIntStateOf(0) } // 0 = ultimele 5 minute, 1 = 24 de ore

    // Cât e deschis ecranul măsurăm la 2 secunde. Măsurătorile rămân și după ce ieși:
    // tamponul comun trăiește cu aplicația, iar istoricul e salvat în fișier.
    LaunchedEffect(Unit) {
        history = withContext(Dispatchers.IO) { CpuHistory.load(context) }
        var lastSaved = 0L
        var lastLoaded = System.currentTimeMillis()
        while (true) {
            val sample = withContext(Dispatchers.IO) { CpuMonitor.sample(context) }
            CpuLive.add(sample)
            live = CpuLive.snapshot()
            if (sample.time - lastSaved >= 30_000L) {
                lastSaved = sample.time
                withContext(Dispatchers.IO) { CpuHistory.append(context, sample) }
            }
            if (sample.time - lastLoaded >= 60_000L) {
                lastLoaded = sample.time
                history = withContext(Dispatchers.IO) { CpuHistory.load(context) }
            }
            delay(2_000)
        }
    }

    val now = live.lastOrNull()
    val tempKnown = live.any { it.tempC != null } || history.any { it.tempC != null }
    val loadColor = MaterialTheme.colorScheme.tertiary

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text("Procesor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                CpuStat(
                    if (tempKnown) "Temperatură" else "Nivel termic",
                    when {
                        now?.tempC != null -> "${fmt1(now.tempC)} °C"
                        now?.thermalPct != null -> "${now.thermalPct}%"
                        else -> "–"
                    },
                    Modifier.weight(1f),
                    warn = (now?.tempC ?: 0f) >= 70f || (now?.thermalPct ?: 0) >= 80,
                )
                CpuStat("Lucrează", now?.loadPct?.let { "$it%" } ?: "–", Modifier.weight(1f))
                CpuStat(
                    "Stare",
                    CpuMonitor.statusText(now?.status),
                    Modifier.weight(1f),
                    warn = (now?.status ?: 0) >= 3,
                )
            }
            if (now != null && !tempKnown) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Telefonul nu lasă aplicațiile să citească temperatura exactă a procesorului, " +
                        "așa că arăt nivelul termic dat de Android: 100% = limita la care telefonul începe să încetinească.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = range == 0, onClick = { range = 0 }, label = { Text("Acum (5 min)") })
                FilterChip(selected = range == 1, onClick = { range = 1 }, label = { Text("24 de ore") })
            }
            Spacer(Modifier.height(8.dp))
            CpuChart(
                samples = if (range == 0) {
                    val from = System.currentTimeMillis() - LIVE_SPAN_MS - 60_000L
                    (history.filter { it.time >= from } + live).sortedBy { it.time }.distinctBy { it.time }
                } else {
                    history + live.takeLast(1)
                },
                spanMs = if (range == 0) LIVE_SPAN_MS else HistoryStore.DAY_MS,
                loadColor = loadColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
            )
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                CpuAxisLabel(if (range == 0) "acum 5 min" else "acum 24 h")
                CpuAxisLabel(if (range == 0) "acum 2,5 min" else "acum 12 h")
                CpuAxisLabel("acum")
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CpuLegendDot(TEMP_COLOR)
                Text(
                    if (tempKnown) " temperatură (°C)" else " nivel termic (%)",
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(Modifier.width(16.dp))
                CpuLegendDot(loadColor)
                Text(" lucrează (%)", style = MaterialTheme.typography.labelSmall)
            }
            if (range == 1 && history.size < 3) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Graficul pe 24 de ore se umple treptat: cât ecranul e aprins, EcoBaterie notează " +
                        "procesorul la fiecare 30 de secunde, iar cu ecranul stins cam la 15 minute.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CpuStat(label: String, value: String, modifier: Modifier = Modifier, warn: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CpuAxisLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun CpuLegendDot(color: Color) {
    Box(
        Modifier
            .size(10.dp)
            .background(color, CircleShape)
    )
}

/** Două linii pe aceeași scară 0–100: temperatura (°C) sau nivelul termic (%), și cât lucrează (%). */
@Composable
private fun CpuChart(samples: List<CpuSample>, spanMs: Long, loadColor: Color, modifier: Modifier = Modifier) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.clipToBounds()) {
        val end = System.currentTimeMillis()
        val start = end - spanMs
        val pad = 6.dp.toPx()
        val chartHeight = size.height - 2 * pad
        val maxGap = if (spanMs <= LIVE_SPAN_MS) 40_000L else 45 * 60_000L
        fun x(t: Long): Float = (t - start).toFloat() / spanMs * size.width
        fun y(v: Float): Float = pad + chartHeight * (1f - (v / 100f).coerceIn(0f, 1f))

        for (level in listOf(0f, 25f, 50f, 75f, 100f)) {
            drawLine(gridColor, Offset(0f, y(level)), Offset(size.width, y(level)), strokeWidth = 1.dp.toPx())
        }

        fun line(color: Color, value: (CpuSample) -> Float?) {
            var prevTime = 0L
            var prevValue: Float? = null
            for (s in samples) {
                if (s.time < start - maxGap) continue
                val v = value(s) ?: continue
                val pv = prevValue
                if (pv != null && s.time - prevTime <= maxGap) {
                    drawLine(
                        color = color,
                        start = Offset(x(prevTime), y(pv)),
                        end = Offset(x(s.time), y(v)),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                prevTime = s.time
                prevValue = v
            }
            if (prevValue != null) {
                drawCircle(color, radius = 4.dp.toPx(), center = Offset(x(prevTime).coerceAtMost(size.width - 4.dp.toPx()), y(prevValue!!)))
            }
        }

        line(loadColor) { it.loadPct?.toFloat() }
        line(TEMP_COLOR) { it.tempC ?: it.thermalPct?.toFloat() }
    }
}
