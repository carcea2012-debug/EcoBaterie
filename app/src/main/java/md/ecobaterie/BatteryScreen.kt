@file:OptIn(ExperimentalMaterial3Api::class)

package md.ecobaterie

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun BatteryScreen(battery: BatteryInfo?) {
    val context = LocalContext.current
    var history by remember { mutableStateOf<List<HistoryPoint>>(emptyList()) }
    LaunchedEffect(Unit) {
        history = withContext(Dispatchers.IO) { HistoryStore.load(context) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("EcoBaterie", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (battery == null) {
            Text("Nu pot citi starea bateriei pe acest dispozitiv.")
        } else {
            StatusCard(battery)
            HistoryCard(history, battery)
            CpuCard()
        }
        ChargeAlertCard()
    }
}

@Composable
private fun StatusCard(b: BatteryInfo) {
    val context = LocalContext.current
    val remaining = remember(b.level, b.isCharging) {
        if (b.isCharging) Battery.chargeTimeRemaining(context) else null
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BatteryRing(level = b.level, charging = b.isCharging)
            Spacer(Modifier.height(12.dp))
            Text(b.statusText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (remaining != null) {
                Text(
                    "Plină în aproximativ ${formatDuration(remaining)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                Stat("Temperatură", "${fmt1(b.temperatureC)} °C", Modifier.weight(1f), warn = b.temperatureC >= 40f)
                Stat("Tensiune", if (b.volts > 0f) "${fmt2(b.volts)} V" else "–", Modifier.weight(1f))
                Stat(
                    "Sănătate",
                    b.healthText,
                    Modifier.weight(1f),
                    warn = b.health != BatteryManager.BATTERY_HEALTH_GOOD &&
                        b.health != BatteryManager.BATTERY_HEALTH_UNKNOWN,
                )
            }
            if (b.temperatureC >= 40f) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Bateria e fierbinte. Scoate husa, evită soarele și nu juca jocuri cât se încarcă.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier, warn: Boolean = false) {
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
private fun BatteryRing(level: Int, charging: Boolean) {
    val ringColor = when {
        level <= 15 -> Color(0xFFE53935)
        level <= 30 -> Color(0xFFFB8C00)
        else -> MaterialTheme.colorScheme.primary
    }
    val trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    Box(Modifier.size(170.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = trackColor, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                topLeft = topLeft, size = arcSize, style = Stroke(width = stroke),
            )
            drawArc(
                color = ringColor, startAngle = -90f, sweepAngle = 360f * level / 100f, useCenter = false,
                topLeft = topLeft, size = arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$level%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            if (charging) {
                Text("⚡ se încarcă", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun HistoryCard(history: List<HistoryPoint>, b: BatteryInfo) {
    // Istoricul salvat + punctul de acum, ca graficul să fie mereu la zi.
    val points = remember(history, b.level, b.isPlugged) {
        history + HistoryPoint(System.currentTimeMillis(), b.level, b.isPlugged)
    }
    val rate = remember(points) { HistoryStore.dischargeRatePerHour(points) }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text("Ultimele 24 de ore", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (rate == null) {
                Text(
                    "Adun date. Estimarea consumului apare după aproximativ o oră de folosire pe baterie.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text("Consum mediu: ${fmt1(rate)}% pe oră", style = MaterialTheme.typography.bodyLarge)
                if (!b.isPlugged && rate >= 0.1) {
                    val hoursLeft = b.level / rate
                    Text(
                        "Autonomie estimată: ~${formatDuration((hoursLeft * 3_600_000).toLong())}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            HistoryChart(
                points,
                Modifier
                    .fillMaxWidth()
                    .height(150.dp),
            )
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AxisLabel("acum 24 h")
                AxisLabel("acum 12 h")
                AxisLabel("acum")
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LegendDot(MaterialTheme.colorScheme.primary)
                Text(" pe baterie", style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.width(16.dp))
                LegendDot(MaterialTheme.colorScheme.tertiary)
                Text(" la încărcat", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun AxisLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun LegendDot(color: Color) {
    Box(
        Modifier
            .size(10.dp)
            .background(color, CircleShape)
    )
}

@Composable
private fun HistoryChart(points: List<HistoryPoint>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.primary
    val chargeColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.clipToBounds()) {
        val end = System.currentTimeMillis()
        val start = end - HistoryStore.DAY_MS
        val pad = 6.dp.toPx()
        val chartHeight = size.height - 2 * pad
        fun x(t: Long): Float = (t - start).toFloat() / HistoryStore.DAY_MS * size.width
        fun y(level: Int): Float = pad + chartHeight * (1f - level / 100f)

        for (l in listOf(0, 25, 50, 75, 100)) {
            drawLine(gridColor, Offset(0f, y(l)), Offset(size.width, y(l)), strokeWidth = 1.dp.toPx())
        }

        val visible = points.filter { it.time >= start - HistoryStore.MAX_GAP_MS }
        for (i in 1 until visible.size) {
            val a = visible[i - 1]
            val c = visible[i]
            if (c.time - a.time > HistoryStore.MAX_GAP_MS) continue
            drawLine(
                color = if (a.plugged || c.plugged) chargeColor else lineColor,
                start = Offset(x(a.time), y(a.level)),
                end = Offset(x(c.time), y(c.level)),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        visible.lastOrNull()?.let { last ->
            drawCircle(
                color = if (last.plugged) chargeColor else lineColor,
                radius = 5.dp.toPx(),
                center = Offset(x(last.time).coerceAtMost(size.width - 5.dp.toPx()), y(last.level)),
            )
        }
    }
}

@Composable
private fun ChargeAlertCard() {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var enabled by remember { mutableStateOf(prefs.alertEnabled) }
    var threshold by remember { mutableIntStateOf(prefs.alertThreshold) }
    var notificationsOn by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsOn = granted
        enabled = true
        ChargeAlert.enable(context)
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Alertă la încărcare", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Te anunț când bateria ajunge la $threshold%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        if (!on) {
                            enabled = false
                            ChargeAlert.disable(context)
                        } else if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            enabled = true
                            ChargeAlert.enable(context)
                        }
                    },
                )
            }
            Slider(
                value = threshold.toFloat(),
                onValueChange = { threshold = ((it / 5f).roundToInt() * 5).coerceIn(60, 100) },
                valueRange = 60f..100f,
                steps = 7,
                onValueChangeFinished = {
                    prefs.alertThreshold = threshold
                    prefs.alertNotified = false
                    if (enabled) ChargeAlert.checkSoon(context, 0)
                },
            )
            Text(
                "Dacă încarci până la 80–85% în loc de 100%, bateria se uzează mai încet și ține mai mulți ani.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (enabled && !notificationsOn) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Notificările sunt oprite pentru EcoBaterie, așa că alerta nu poate apărea.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = {
                    Shortcuts.openScreen(
                        context,
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                }) { Text("Activează notificările") }
            }
        }
    }
}
