package md.ecobaterie

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LaunchableApp(val packageName: String, val label: String, val icon: ImageBitmap?)

/** Ecranul de start minimalist al modului Ultra (ca „Economisire maximă” de la Samsung). */
object UltraHome {
    const val MAX_APPS = 6

    private fun component(context: Context) = ComponentName(context, UltraHomeActivity::class.java)

    fun enable(context: Context) {
        context.packageManager.setComponentEnabledSetting(
            component(context),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    fun disable(context: Context) {
        context.packageManager.setComponentEnabledSetting(
            component(context),
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(component(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** True dacă butonul Acasă deschide acum ecranul Ultra. */
    fun isDefaultHome(context: Context): Boolean {
        val info = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        return info?.activityInfo?.name == UltraHomeActivity::class.java.name
    }

    /** Fereastra de sistem „Setezi EcoBaterie ca aplicație de start?”. */
    fun requestDefaultHomeIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                return roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
            }
        }
        return Intent(Settings.ACTION_HOME_SETTINGS)
    }

    fun goHome(context: Context) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            // nimic
        }
    }

    /** Oprește ecranul Ultra și revine la ecranul de start obișnuit (ex. One UI Home). */
    fun leave(context: Context) {
        disable(context)
        goHome(context)
    }

    fun defaultApps(context: Context): Set<String> {
        val result = linkedSetOf<String>()
        try {
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { result += it }
        } catch (e: Exception) {
            // fără telefon
        }
        try {
            Telephony.Sms.getDefaultSmsPackage(context)?.let { result += it }
        } catch (e: Exception) {
            // fără SMS
        }
        return result
    }

    fun chosenPackages(context: Context): Set<String> = Prefs(context).ultraApps ?: defaultApps(context)

    /** Aplicațiile cu iconiță în meniu; [only] = doar acestea (null = toate). */
    @Suppress("DEPRECATION")
    fun loadApps(context: Context, only: Set<String>?): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .filter { only == null || it.activityInfo.packageName in only }
            .distinctBy { it.activityInfo.packageName }
            .map { ri ->
                LaunchableApp(
                    packageName = ri.activityInfo.packageName,
                    label = ri.loadLabel(pm).toString(),
                    icon = runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun launch(context: Context, packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // aplicația a fost dezinstalată între timp
        }
    }
}

private val UltraColors = darkColorScheme(
    primary = Color(0xFF8CD99B),
    onPrimary = Color(0xFF00391A),
    background = Color.Black,
    onBackground = Color(0xFFE6E6E6),
    surface = Color.Black,
    onSurface = Color(0xFFE6E6E6),
)

class UltraHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // Pe ecranul de start, butonul Înapoi nu are unde să ducă.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })
        setContent {
            MaterialTheme(colorScheme = UltraColors) {
                UltraHomeScreen(
                    onOpenEco = {
                        startActivity(
                            Intent(this@UltraHomeActivity, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onExit = { exitUltra() },
                )
            }
        }
    }

    private fun exitUltra() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                Prefs(applicationContext).heatActive = false
                PowerModes.apply(applicationContext, PowerMode.NORMAL)
            }
            UltraHome.leave(this@UltraHomeActivity)
            finish()
        }
    }
}

@Composable
private fun UltraHomeScreen(onOpenEco: () -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    val battery = rememberBatteryInfo()
    var apps by remember { mutableStateOf<List<LaunchableApp>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        now = System.currentTimeMillis()
        refresh++
    }
    LaunchedEffect(refresh) {
        apps = withContext(Dispatchers.IO) {
            UltraHome.loadApps(context, UltraHome.chosenPackages(context)).take(UltraHome.MAX_APPS)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000L - now % 60_000L)
        }
    }

    val light = Color(0xFFE6E6E6)
    val dim = Color(0xFF9E9E9E)
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
            .padding(24.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Text(formatClock(now), color = light, fontSize = 72.sp, fontWeight = FontWeight.Light)
        Text(formatDay(now), color = dim, fontSize = 18.sp)
        Spacer(Modifier.height(12.dp))
        val level = battery?.level?.toString() ?: "–"
        val temp = battery?.let { " · ${fmt1(it.temperatureC)} °C" } ?: ""
        Text("Baterie $level%$temp · Mod Ultra", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)

        Spacer(Modifier.weight(1f))

        if (apps.isEmpty()) {
            Text("Nu ai ales aplicații. Deschide EcoBaterie → Moduri.", color = dim)
        }
        apps.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { app ->
                    UltraAppTile(app, Modifier.weight(1f)) { UltraHome.launch(context, app.packageName) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onOpenEco) { Text("EcoBaterie", color = light) }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onExit) { Text("Ieși din Ultra", color = light) }
        }
    }
}

@Composable
private fun UltraAppTile(app: LaunchableApp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val gray = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF161616))
            .clickable(onClick = onClick)
            .padding(vertical = 18.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val icon = app.icon
        if (icon != null) {
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(48.dp), colorFilter = gray)
            Spacer(Modifier.height(8.dp))
        }
        Text(
            app.label,
            color = Color(0xFFE6E6E6),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
