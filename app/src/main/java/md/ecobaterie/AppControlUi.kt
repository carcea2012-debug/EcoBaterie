@file:OptIn(ExperimentalMaterial3Api::class)

package md.ecobaterie

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

private val STOP_DELAYS = listOf(
    5 to "Imediat",
    60 to "După 1 min",
    300 to "După 5 min",
)

/** Starea conexiunii cu Shizuku, actualizată automat. */
@Composable
fun rememberShizukuState(): ShizukuState {
    val context = LocalContext.current
    var state by remember { mutableStateOf(ShizukuState.read(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state = ShizukuState.read(context) }
    DisposableEffect(Unit) {
        val received = Shizuku.OnBinderReceivedListener { state = ShizukuState.read(context) }
        val dead = Shizuku.OnBinderDeadListener { state = ShizukuState.read(context) }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
        }
    }
    return state.copy(refresh = { state = ShizukuState.read(context) })
}

data class ShizukuState(
    val installed: Boolean,
    val running: Boolean,
    val connected: Boolean,
    val refresh: () -> Unit = {},
) {
    companion object {
        fun read(context: Context) = ShizukuState(
            installed = AppControl.isShizukuInstalled(context),
            running = Shell.isRunning(),
            connected = Shell.hasPermission(),
        )
    }
}

fun openShizukuInStore(context: Context) {
    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${AppControl.SHIZUKU_PACKAGE}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(market)
    } catch (e: ActivityNotFoundException) {
        Shortcuts.openScreen(
            context,
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${AppControl.SHIZUKU_PACKAGE}")),
        )
    }
}

fun openShizuku(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(AppControl.SHIZUKU_PACKAGE)
    if (intent != null) Shortcuts.openScreen(context, intent) else openShizukuInStore(context)
}

/** Pașii de conectare la Shizuku, cu butonul potrivit pentru fiecare stare. */
@Composable
fun ShizukuSetup(state: ShizukuState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var showHelp by remember { mutableStateOf(false) }
    when {
        !state.installed -> {
            Text("Pasul 1: instalează Shizuku (gratuit).", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Button(onClick = { openShizukuInStore(context) }) { Text("Instalează Shizuku") }
        }
        !state.running -> {
            Text("Pasul 2: pornește Shizuku.", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { openShizuku(context) }) { Text("Deschide Shizuku") }
                TextButton(onClick = { showHelp = !showHelp }) { Text(if (showHelp) "Ascunde pașii" else "Cum îl pornesc?") }
            }
        }
        !state.connected -> {
            Text("Pasul 3: conectează EcoBaterie la Shizuku.", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Button(onClick = {
                Shell.requestPermission { ok ->
                    state.refresh()
                    onMessage(if (ok) "Conectat la Shizuku." else "Nu ai permis accesul în Shizuku.")
                }
            }) { Text("Conectează") }
        }
        else -> Text(
            "✓ Shizuku conectat",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    if (state.installed && !state.running && showHelp) {
        Text(
            "1. Conectează-te la Wi-Fi.\n" +
                "2. Settings → About phone → Software information → atinge de 7 ori „Build number”.\n" +
                "3. Deschide Shizuku → la „Start via Wireless debugging” apasă „Pairing” și urmează pașii: " +
                "Settings → Developer options → Wireless debugging → „Pair device with pairing code”, " +
                "apoi scrie codul în notificarea Shizuku.\n" +
                "4. În Shizuku apasă „Start”.\n" +
                "5. Revino aici și apasă „Conectează”.\n\n" +
                "După fiecare repornire a telefonului: deschide Shizuku și apasă din nou „Start”.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Alegerea metodei: auto-click (fără alte aplicații) sau Shizuku (invizibil). */
@Composable
private fun ControlMethodSetup(shizuku: ShizukuState, clickOn: Boolean, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var showShizuku by remember { mutableStateOf(false) }
    when {
        shizuku.connected -> Text(
            "✓ Metodă: Shizuku (invizibil)",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        clickOn -> Text(
            "✓ Metodă: auto-click. Când oprește o aplicație, vezi o clipă un ecran negru cu un punct verde.",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        else -> {
            Text(
                "Pornește auto-click-ul (o singură dată):",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "1. Apasă „Activează auto-click” → Installed apps (sau Downloaded apps) → EcoBaterie auto-click → On.\n" +
                    "2. Dacă apare „Restricted setting”: apasă „Pagina EcoBaterie”, apoi ⋮ (sus dreapta) → " +
                    "„Allow restricted settings”, și reia pasul 1.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    Shortcuts.openScreen(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Activează auto-click") }
                TextButton(onClick = { Shortcuts.openAppDetails(context, context.packageName) }) {
                    Text("Pagina EcoBaterie")
                }
            }
            TextButton(onClick = { showShizuku = !showShizuku }) {
                Text(if (showShizuku) "Ascunde varianta Shizuku" else "Sau: varianta invizibilă, cu Shizuku")
            }
            if (showShizuku) ShizukuSetup(shizuku, onMessage)
        }
    }
}

@Composable
fun AppControlCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }
    val shizuku = rememberShizukuState()

    var controlled by remember { mutableStateOf(prefs.controlledApps) }
    var autoRestrict by remember { mutableStateOf(prefs.autoRestrict) }
    var autoStop by remember { mutableStateOf(prefs.autoStop) }
    var delaySec by remember { mutableIntStateOf(prefs.stopDelaySec) }
    var showPicker by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var clickOn by remember { mutableStateOf(ClickService.isEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { clickOn = ClickService.isEnabled(context) }

    fun needsConnection(): Boolean {
        if (shizuku.connected || ClickService.instance != null) return false
        message = if (clickOn) "Auto-click-ul pornește… încearcă din nou peste câteva secunde."
        else "Alege mai întâi o metodă: auto-click sau Shizuku (mai sus)."
        return true
    }

    fun slowNote(): String =
        if (AppControl.method() == ControlMethod.AUTO_CLICK) " Durează câteva secunde fiecare; nu atinge ecranul până termină." else ""

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Control automat", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Pune aplicațiile alese pe „Restricted” și le oprește forțat după ce ieși din ele.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ControlMethodSetup(shizuku, clickOn) { message = it }

            HorizontalDivider()

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Aplicații controlate: ${controlled.size}",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                OutlinedButton(onClick = { showPicker = true }) { Text("Alege") }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pune-le pe Restricted", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Nu mai consumă baterie în fundal.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoRestrict,
                    onCheckedChange = { on ->
                        if (needsConnection()) return@Switch
                        autoRestrict = on
                        prefs.autoRestrict = on
                        busy = true
                        scope.launch {
                            val apps = AppControl.targets(context)
                            val n = withContext(Dispatchers.IO) { AppControl.applyRestrictions(apps, on) }
                            busy = false
                            message = (
                                if (on) "Pun pe Restricted $n din ${apps.size} aplicații."
                                else "Pun înapoi pe Optimized $n din ${apps.size} aplicații."
                                ) + slowNote()
                        }
                    },
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Oprire forțată după ce ieși", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Și imediat ce se stinge ecranul.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoStop,
                    onCheckedChange = { on ->
                        if (on && needsConnection()) return@Switch
                        if (on && !AppUsage.hasAccess(context)) {
                            message = "Activează întâi „Usage access” pentru EcoBaterie (butonul de mai jos, din lista Aplicații)."
                            Shortcuts.openScreen(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                            return@Switch
                        }
                        autoStop = on
                        prefs.autoStop = on
                        AppControl.updateGuard(context)
                        message = if (on) "Oprirea automată e pornită." else "Oprirea automată e oprită."
                    },
                )
            }

            if (autoStop) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    STOP_DELAYS.forEach { (sec, label) ->
                        FilterChip(
                            selected = delaySec == sec,
                            onClick = {
                                delaySec = sec
                                prefs.stopDelaySec = sec
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    if (needsConnection()) return@OutlinedButton
                    busy = true
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { AppControl.stopAllNow(context) }
                        busy = false
                        message = "Opresc forțat $n aplicații." + slowNote()
                    }
                },
                enabled = !busy && controlled.isNotEmpty(),
            ) { Text("Oprește-le acum") }

            if (busy) CircularProgressIndicator(Modifier.size(24.dp))
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }

            Text(
                "Atenție: de la aplicațiile controlate nu primești notificări până nu le deschizi. " +
                    "Nu adăuga WhatsApp, Telegram, muzica sau navigația dacă ai nevoie de ele în fundal.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    if (showPicker) {
        ControlledAppPicker(
            initial = controlled,
            onDismiss = { showPicker = false },
            onSave = { chosen ->
                val previous = controlled
                controlled = chosen
                prefs.controlledApps = chosen
                showPicker = false
                if (autoRestrict && shizuku.connected) {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            AppControl.applyRestrictions(chosen - previous, true)
                            AppControl.applyRestrictions(previous - chosen, false)
                        }
                        message = "Am actualizat restricțiile."
                    }
                }
            },
        )
    }
}

@Composable
private fun ControlledAppPicker(initial: Set<String>, onDismiss: () -> Unit, onSave: (Set<String>) -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<LaunchableApp>?>(null) }
    var chosen by remember { mutableStateOf(initial) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val skip = AppControl.protectedPackages(context)
            UltraHome.loadApps(context, null).filter { it.packageName !in skip }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onSave(chosen) }) { Text("Salvează") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anulează") } },
        title = { Text("Aplicații controlate (${chosen.size})") },
        text = {
            val list = apps
            if (list == null) {
                CircularProgressIndicator()
            } else {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(list, key = { it.packageName }) { app ->
                        val checked = app.packageName in chosen
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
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
                            Checkbox(checked = checked, onCheckedChange = null)
                        }
                    }
                }
            }
        },
    )
}
