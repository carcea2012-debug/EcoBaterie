@file:OptIn(ExperimentalMaterial3Api::class)

package md.ecobaterie

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.math.roundToInt

private val TIMEOUTS = listOf(
    15_000 to "15 s",
    30_000 to "30 s",
    60_000 to "1 min",
    120_000 to "2 min",
    300_000 to "5 min",
)

@Composable
fun SaveScreen() {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Economisire", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        ScreenCard()
        ShortcutsCard()
        TipsCard()
    }
}

@Composable
private fun ScreenCard() {
    val context = LocalContext.current
    var canWrite by remember { mutableStateOf(ScreenSettings.canWrite(context)) }
    var auto by remember { mutableStateOf(ScreenSettings.isAutoBrightness(context)) }
    var brightness by remember { mutableFloatStateOf(ScreenSettings.brightness(context) / 255f) }
    var timeout by remember { mutableIntStateOf(ScreenSettings.screenTimeout(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canWrite = ScreenSettings.canWrite(context)
        auto = ScreenSettings.isAutoBrightness(context)
        brightness = ScreenSettings.brightness(context) / 255f
        timeout = ScreenSettings.screenTimeout(context)
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text("Ecran", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Ecranul e cel mai mare consumator. Luminozitatea mai mică și stingerea rapidă ajută cel mai mult.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            if (!canWrite) {
                Text(
                    "Ca să pot schimba luminozitatea și stingerea ecranului, permite-mi „Modificarea setărilor de sistem”.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { Shortcuts.openScreen(context, ScreenSettings.requestWriteIntent(context)) }) {
                    Text("Permite modificarea")
                }
            } else {
                FilledTonalButton(
                    onClick = {
                        val low = 0.25f
                        brightness = low
                        auto = false
                        timeout = 30_000
                        ScreenSettings.setBrightness(context, (low * 255).roundToInt())
                        ScreenSettings.setScreenTimeout(context, 30_000)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Mod economic: luminozitate 25%, stingere la 30 s") }

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Luminozitate automată", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = auto, onCheckedChange = {
                        auto = it
                        ScreenSettings.setAutoBrightness(context, it)
                    })
                }
                Text(
                    "Luminozitate: ${(brightness * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Slider(
                    value = brightness,
                    onValueChange = {
                        brightness = it
                        auto = false
                        ScreenSettings.setBrightness(context, (it * 255).roundToInt())
                    },
                    valueRange = 0.01f..1f,
                )

                Spacer(Modifier.height(4.dp))
                Text("Stinge ecranul după", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TIMEOUTS.forEach { (ms, label) ->
                        FilterChip(
                            selected = timeout == ms,
                            onClick = {
                                timeout = ms
                                ScreenSettings.setScreenTimeout(context, ms)
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutsCard() {
    val context = LocalContext.current
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Scurtături", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Android nu lasă aplicațiile să oprească singure Wi-Fi-ul sau să pornească modul de economisire, " +
                    "dar te duc direct acolo dintr-o atingere.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Shortcuts.all.chunked(2).forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { shortcut ->
                        OutlinedCard(
                            onClick = { Shortcuts.openScreen(context, shortcut.intent()) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(shortcut.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    shortcut.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private val TIPS = listOf(
    "Folosește tema întunecată. Pe ecranele OLED economisește vizibil.",
    "La semnal slab, telefonul consumă mult căutând rețea. Unde nu ai acoperire, pune modul avion.",
    "Dă locația aplicațiilor doar „în timpul utilizării”, nu „mereu”.",
    "Oprește notificările aplicațiilor de care nu ai nevoie, fiindcă fiecare aprinde ecranul.",
    "Evită căldura: peste 35 °C bateria se uzează mai repede.",
    "Ține încărcarea între 20% și 80% ca bateria să dureze mai mulți ani.",
)

@Composable
private fun TipsCard() {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sfaturi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            TIPS.forEach { tip ->
                Row {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Text(tip, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
