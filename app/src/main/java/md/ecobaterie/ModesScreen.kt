@file:OptIn(ExperimentalMaterial3Api::class)

package md.ecobaterie

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val ADB_COMMAND = "adb shell pm grant md.ecobaterie android.permission.WRITE_SECURE_SETTINGS"

@Composable
fun ModesScreen(battery: BatteryInfo?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }

    var mode by remember { mutableStateOf(prefs.mode) }
    var canWrite by remember { mutableStateOf(PowerModes.hasSystemWrite(context)) }
    var advanced by remember { mutableStateOf(PowerModes.hasAdvanced(context)) }
    var ultraHome by remember { mutableStateOf(prefs.ultraHome) }
    var autoHeat by remember { mutableStateOf(prefs.autoHeat) }
    var heatActive by remember { mutableStateOf(prefs.heatActive) }
    var isDefaultHome by remember { mutableStateOf(UltraHome.isDefaultHome(context)) }
    var chosenCount by remember { mutableIntStateOf(UltraHome.chosenPackages(context).size) }
    var result by remember { mutableStateOf<ApplyResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    fun refreshState() {
        canWrite = PowerModes.hasSystemWrite(context)
        advanced = PowerModes.hasAdvanced(context)
        isDefaultHome = UltraHome.isDefaultHome(context)
        mode = prefs.mode
        heatActive = prefs.heatActive
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshState() }
    // Modul se poate schimba și singur (Ultra la căldură), așa că urmărim temperatura.
    LaunchedEffect(battery?.temperatureC) {
        mode = prefs.mode
        heatActive = prefs.heatActive
    }

    val homeRoleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefaultHome = UltraHome.isDefaultHome(context)
        if (isDefaultHome) UltraHome.goHome(context)
    }

    fun requestHome() {
        try {
            homeRoleLauncher.launch(UltraHome.requestDefaultHomeIntent(context))
        } catch (e: ActivityNotFoundException) {
            Shortcuts.openScreen(context, Intent(Settings.ACTION_SETTINGS))
        }
    }

    fun select(target: PowerMode) {
        if (busy) return
        if (!canWrite) {
            Shortcuts.openScreen(context, ScreenSettings.requestWriteIntent(context))
            return
        }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                prefs.heatActive = false // alegerea ta manuală are prioritate
                PowerModes.apply(context, target)
            }
            result = r
            mode = target
            heatActive = false
            busy = false
            if (target == PowerMode.ULTRA && prefs.ultraHome) {
                UltraHome.enable(context)
                if (UltraHome.isDefaultHome(context)) UltraHome.goHome(context) else requestHome()
            } else if (target != PowerMode.ULTRA) {
                UltraHome.disable(context)
                isDefaultHome = false
            }
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        autoHeat = true
        HeatGuard.enable(context)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Moduri", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Modurile EcoBaterie sunt separate de cele Samsung. Când revii la Normal, " +
                "îți pun înapoi exact setările pe care le aveai.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!canWrite) {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Un pas înainte", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Ca să pot schimba luminozitatea și restul setărilor, permite " +
                            "„Modificarea setărilor de sistem” pentru EcoBaterie.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = { Shortcuts.openScreen(context, ScreenSettings.requestWriteIntent(context)) }) {
                        Text("Permite modificarea")
                    }
                }
            }
        }

        // Ultra automat la căldură
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Ultra automat la ${HeatGuard.HOT_C.toInt()} °C",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Când bateria ajunge la ${HeatGuard.HOT_C.toInt()} °C pornesc Ultra. " +
                                "Când scade sub ${HeatGuard.COOL_C.toInt()} °C revin la modul de dinainte.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = autoHeat,
                        onCheckedChange = { on ->
                            if (on) {
                                if (!canWrite) {
                                    Shortcuts.openScreen(context, ScreenSettings.requestWriteIntent(context))
                                } else if (
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                    PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    autoHeat = true
                                    HeatGuard.enable(context)
                                }
                            } else {
                                autoHeat = false
                                scope.launch {
                                    withContext(Dispatchers.IO) { HeatGuard.disable(context) }
                                    refreshState()
                                }
                            }
                        },
                    )
                }
                if (battery != null) {
                    Spacer(Modifier.height(8.dp))
                    val hot = battery.temperatureC >= HeatGuard.HOT_C
                    Text(
                        "Acum: ${fmt1(battery.temperatureC)} °C" +
                            if (autoHeat && heatActive) " · Ultra pornit din cauza căldurii" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (hot) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        PowerMode.entries.forEach { m ->
            val lines = PowerModes.describe(context, m).toMutableList()
            if (m == PowerMode.ULTRA && ultraHome) lines += "Ecran de start negru, doar cu aplicațiile alese" to false
            ModeCard(
                mode = m,
                active = mode == m,
                lines = lines,
                hasAdvanced = advanced,
                onClick = { select(m) },
            )
        }
        Text(
            "* necesită permisiunea avansată (vezi mai jos). Atinge modul activ ca să-l reaplici.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        result?.let { ResultCard(it) }

        // Ecranul de start Ultra
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ecran de start Ultra", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "În modul Ultra pornit de tine, butonul Acasă arată un ecran negru cu ceas, " +
                                "baterie și doar aplicațiile alese, ca la „Economisire maximă” de la Samsung.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = ultraHome,
                        onCheckedChange = { on ->
                            ultraHome = on
                            prefs.ultraHome = on
                            if (!on) {
                                UltraHome.disable(context)
                                isDefaultHome = false
                            } else if (mode == PowerMode.ULTRA) {
                                UltraHome.enable(context)
                                requestHome()
                            }
                        },
                    )
                }
                OutlinedButton(onClick = { showPicker = true }) {
                    Text("Alege aplicațiile ($chosenCount din ${UltraHome.MAX_APPS})")
                }
                if (mode == PowerMode.ULTRA && ultraHome) {
                    if (isDefaultHome) {
                        TextButton(onClick = { UltraHome.goHome(context) }) { Text("Deschide ecranul Ultra") }
                    } else {
                        Text(
                            "Ecranul Ultra nu e setat ca ecran de start.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Button(onClick = {
                            UltraHome.enable(context)
                            requestHome()
                        }) { Text("Setează ecranul Ultra") }
                    }
                }
            }
        }

        AdvancedCard(advanced, onChanged = { refreshState() })
    }

    if (showPicker) {
        UltraAppPicker(onDismiss = {
            showPicker = false
            chosenCount = UltraHome.chosenPackages(context).size
        })
    }
}

@Composable
private fun ModeCard(
    mode: PowerMode,
    active: Boolean,
    lines: List<Pair<String, Boolean>>,
    hasAdvanced: Boolean,
    onClick: () -> Unit,
) {
    val border = if (active) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else CardDefaults.outlinedCardBorder()
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth(), border = border) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    mode.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (active) {
                    Text(
                        "ACTIV",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(mode.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (lines.isEmpty()) {
                Text(
                    "• Pune înapoi luminozitatea, stingerea ecranului și restul setărilor tale",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            lines.forEach { (text, adv) ->
                val unavailable = adv && !hasAdvanced
                Text(
                    "• $text" + if (adv) " *" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (unavailable) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ResultCard(r: ApplyResult) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Mod ${r.mode.title} activ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (r.mode == PowerMode.NORMAL) "Am pus înapoi ${settingsCount(r.restored)}."
                else "Am aplicat ${settingsCount(r.applied.size)}.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (r.needsAdvanced.isNotEmpty()) {
                Text(
                    "Necesită permisiunea avansată: ${r.needsAdvanced.joinToString(", ")}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (r.failed.isNotEmpty()) {
                Text(
                    "Telefonul nu a permis: ${r.failed.joinToString(", ")}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AdvancedCard(granted: Boolean, onChanged: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val shizuku = rememberShizukuState()
    var message by remember { mutableStateOf<String?>(null) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Permisiune avansată *", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (granted) {
                Text(
                    "✓ Activă. Toate setările din moduri pot fi aplicate.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Text(
                    "Android lasă unele setări (economisirea de sistem, animațiile, ecranul alb-negru, 60 Hz, " +
                        "Always On Display) să fie schimbate doar după o aprobare dată o singură dată.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Varianta A, fără calculator, prin Shizuku:",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                ShizukuSetup(shizuku) { message = it }
                if (shizuku.connected) {
                    Button(onClick = {
                        val ok = AppControl.grantSecureSettings(context)
                        message = if (ok) "Gata! Permisiunea avansată e activă. Atinge modul activ ca să-l reaplici."
                        else "Nu a mers. Repornește Shizuku și încearcă din nou."
                        onChanged()
                    }) { Text("Acordă permisiunea prin Shizuku") }
                }
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    "Varianta B, de pe un calculator:",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "1. Pe telefon: Setări → Despre telefon → Informații software → atinge de 7 ori „Număr versiune”. " +
                        "Apoi Setări → Opțiuni dezvoltator → pornește „Depanare USB”.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "2. Pe calculator instalează „Android SDK Platform-Tools” și conectează telefonul prin cablu.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("3. Rulează comanda:", style = MaterialTheme.typography.bodySmall)
                SelectionContainer {
                    Text(
                        ADB_COMMAND,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                    )
                }
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(ADB_COMMAND))
                    Toast.makeText(context, "Comanda a fost copiată", Toast.LENGTH_SHORT).show()
                }) { Text("Copiază comanda") }
                Text(
                    "Restul setărilor din moduri merg și fără ea.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UltraAppPicker(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var apps by remember { mutableStateOf<List<LaunchableApp>?>(null) }
    var chosen by remember { mutableStateOf(UltraHome.chosenPackages(context)) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { UltraHome.loadApps(context, null) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                prefs.ultraApps = chosen
                onDismiss()
            }) { Text("Salvează") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anulează") } },
        title = { Text("Aplicații Ultra (${chosen.size} din ${UltraHome.MAX_APPS})") },
        text = {
            val list = apps
            if (list == null) {
                CircularProgressIndicator()
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.packageName }) { app ->
                        val checked = app.packageName in chosen
                        val canAdd = checked || chosen.size < UltraHome.MAX_APPS
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = canAdd) {
                                    chosen = if (checked) chosen - app.packageName else chosen + app.packageName
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val icon = app.icon
                            if (icon != null) {
                                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(32.dp))
                            } else {
                                Spacer(Modifier.size(32.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                app.label,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Checkbox(checked = checked, onCheckedChange = null, enabled = canAdd)
                        }
                    }
                }
            }
        },
    )
}
