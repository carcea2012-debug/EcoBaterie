package md.ecobaterie

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notifications.createChannels(this)
        ChargeAlert.scheduleAll(this)
        AppControl.updateGuard(this)
        lifecycleScope.launch(Dispatchers.IO) { HistoryStore.record(applicationContext) }
        setContent {
            EcoTheme {
                EcoApp()
            }
        }
    }
}

private enum class Tab(val label: String) {
    BATTERY("Baterie"),
    MODES("Moduri"),
    APPS("Aplicații"),
    TOOLS("Unelte"),
}

@Composable
fun EcoApp() {
    val context = LocalContext.current
    val battery = rememberBatteryInfo()
    var tab by rememberSaveable { mutableStateOf(Tab.BATTERY) }

    // Dacă telefonul e pus la încărcat cu aplicația deschisă, verificăm imediat alerta.
    val plugged = battery?.isPlugged == true
    LaunchedEffect(plugged) {
        if (plugged && Prefs(context).alertEnabled) ChargeAlert.checkSoon(context, 0)
    }

    // Ultra automat la căldură: cu aplicația deschisă reacționăm imediat când temperatura trece pragurile.
    val heatZone = battery?.temperatureC?.let { t ->
        when {
            t >= HeatGuard.HOT_C -> 2
            t <= HeatGuard.COOL_C -> 0
            else -> 1
        }
    }
    LaunchedEffect(heatZone) {
        if (heatZone != null && Prefs(context).autoHeat) HeatGuard.checkSoon(context, 0)
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = {
                            when (t) {
                                Tab.BATTERY -> Icon(painterResource(R.drawable.ic_stat_battery), contentDescription = null)
                                Tab.MODES -> Icon(painterResource(R.drawable.ic_leaf), contentDescription = null)
                                Tab.APPS -> Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                                Tab.TOOLS -> Icon(Icons.Filled.Build, contentDescription = null)
                            }
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (tab) {
                Tab.BATTERY -> BatteryScreen(battery)
                Tab.MODES -> ModesScreen(battery)
                Tab.APPS -> AppsScreen()
                Tab.TOOLS -> SaveScreen()
            }
        }
    }
}
