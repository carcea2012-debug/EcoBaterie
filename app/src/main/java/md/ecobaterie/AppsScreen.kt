@file:OptIn(ExperimentalMaterial3Api::class)

package md.ecobaterie

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppsScreen() {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(AppUsage.hasAccess(context)) }
    var report by remember { mutableStateOf<UsageReport?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    // Reverificăm când utilizatorul se întoarce din Setări.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAccess = AppUsage.hasAccess(context)
        refresh++
    }
    LaunchedEffect(hasAccess, refresh) {
        if (hasAccess) report = withContext(Dispatchers.IO) { AppUsage.load(context) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Aplicații", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Cât a stat fiecare aplicație pe ecran în ultimele 24 de ore. Ecranul aprins consumă cel mai mult, " +
                "deci aplicațiile din vârful listei îți golesc cel mai repede bateria.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        AppControlCard()

        if (!hasAccess) {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Am nevoie de acces la utilizare", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Android cere să pornești manual „Acces la utilizare” pentru EcoBaterie. " +
                            "Caută EcoBaterie în listă și activează comutatorul. Datele rămân doar pe telefon.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = { Shortcuts.openScreen(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                        Text("Deschide setarea")
                    }
                }
            }
        } else {
            val current = report
            when {
                current == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                current.items.isEmpty() -> Text("Încă nu sunt date pentru ultimele 24 de ore.")
                else -> {
                    Text(
                        "Timp total pe ecran: ${formatDuration(current.totalMs)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val maxMs = current.items.maxOf { it.foregroundMs }.coerceAtLeast(1L)
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            current.items.forEach { item ->
                                AppRow(item, maxMs) { Shortcuts.openAppDetails(context, item.packageName) }
                            }
                        }
                    }
                    Text(
                        "Atinge o aplicație ca să o oprești forțat sau să-i restricționezi bateria " +
                            "(în pagina ei: Baterie → Restricționat / Optimizat).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppRow(item: AppUsageItem, maxMs: Long, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = item.icon
        if (icon != null) {
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(40.dp))
        } else {
            Box(
                Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(formatDuration(item.foregroundMs), style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { item.foregroundMs.toFloat() / maxMs },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                strokeCap = StrokeCap.Round,
            )
        }
    }
}
