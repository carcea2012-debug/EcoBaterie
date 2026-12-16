package md.ecobaterie

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

sealed class ClickTask(val key: String, val packageName: String) {
    class ForceStop(packageName: String) : ClickTask("stop:$packageName", packageName)
    class Battery(packageName: String, val restricted: Boolean) : ClickTask("battery:$packageName", packageName)
}

/**
 * Auto-click: deschide pagina aplicației din Setări și apasă în locul tău
 * „Force stop” sau „Battery → Restricted”, apoi revine unde erai.
 * Nu citește nimic din alte aplicații; caută doar butoanele din Setări.
 */
class ClickService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ClickService? = null
            private set

        /** True dacă serviciul e pornit în Setări → Accessibility. */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val me = ComponentName(context, ClickService::class.java)
            return enabled.split(':').any {
                ComponentName.unflattenFromString(it) == me
            }
        }

        private val FORCE_STOP = listOf(
            "Force stop", "Oprire forțată", "Opriți forțat", "Forțați oprirea", "Forțează oprirea",
            "Остановить", "Принудительно остановить",
        )
        private val CONFIRM = listOf(
            "OK", "Force stop", "Oprire forțată", "Opriți forțat", "ОК", "Остановить",
        )
        private val BATTERY = listOf("Battery", "Baterie", "Батарея", "Аккумулятор")
        private val RESTRICTED = listOf(
            "Restricted", "Restricționat", "Restricționată", "Restricționare", "Ограничено", "С ограничениями",
        )
        private val OPTIMIZED = listOf("Optimized", "Optimizat", "Optimizată", "Оптимизировано")
    }

    private val queue = LinkedBlockingQueue<ClickTask>()
    private val queued: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private var worker: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private var cover: View? = null
    private var coverText: TextView? = null
    private var pulse: ObjectAnimator? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        worker = thread(name = "eco-auto-click", isDaemon = true) { loop() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Nu avem nevoie de evenimente; citim ecranul doar cât rulează o sarcină.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        if (instance === this) instance = null
        worker?.interrupt()
        worker = null
        queue.clear()
        queued.clear()
        hideCover()
    }

    // ---------- Fereastra care acoperă Setările cât lucrează auto-click-ul ----------

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    /** Ecran negru cu un punct verde care pulsează; Setările rămân dedesubt, nevăzute. */
    private fun showCover(text: String) {
        main.post {
            if (cover == null) {
                try {
                    val dot = View(this).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor("#8CD99B"))
                        }
                    }
                    val label = TextView(this).apply {
                        setTextColor(Color.parseColor("#E6E6E6"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        gravity = Gravity.CENTER
                    }
                    val layout = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setBackgroundColor(Color.BLACK)
                        addView(dot, LinearLayout.LayoutParams(dp(18f), dp(18f)))
                        addView(
                            label,
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply { topMargin = dp(16f) },
                        )
                    }
                    val params = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.OPAQUE,
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        params.layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                    getSystemService(WindowManager::class.java)?.addView(layout, params)
                    pulse = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.2f).apply {
                        duration = 600
                        repeatMode = ValueAnimator.REVERSE
                        repeatCount = ValueAnimator.INFINITE
                        start()
                    }
                    cover = layout
                    coverText = label
                } catch (e: Exception) {
                    cover = null
                    coverText = null
                }
            }
            coverText?.text = text
        }
    }

    private fun hideCover() {
        main.post {
            pulse?.cancel()
            pulse = null
            cover?.let {
                try {
                    getSystemService(WindowManager::class.java)?.removeView(it)
                } catch (e: Exception) {
                    // deja scoasă
                }
            }
            cover = null
            coverText = null
        }
    }

    /** Pune o sarcină la coadă (fără dubluri). */
    fun enqueue(task: ClickTask): Boolean {
        if (!queued.add(task.key)) return true
        return queue.offer(task)
    }

    private fun loop() {
        while (!Thread.currentThread().isInterrupted) {
            val task = try {
                queue.take()
            } catch (e: InterruptedException) {
                break
            }
            try {
                waitUntilUsable()
                val name = appLabel(task.packageName) ?: task.packageName
                showCover(
                    when (task) {
                        is ClickTask.ForceStop -> "Opresc $name…"
                        is ClickTask.Battery -> if (task.restricted) "Pun $name pe Restricted…" else "Pun $name pe Optimized…"
                    }
                )
                Thread.sleep(200) // fereastra apare înainte să se deschidă Setările
                when (task) {
                    is ClickTask.ForceStop -> doForceStop(task.packageName)
                    is ClickTask.Battery -> doBattery(task.packageName, task.restricted)
                }
                Thread.sleep(400)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                // O sarcină eșuată nu le blochează pe celelalte.
            } finally {
                queued.remove(task.key)
                if (queue.isEmpty()) hideCover()
            }
        }
    }

    /** Setările nu se pot apăsa cu ecranul stins sau blocat: așteptăm deblocarea. */
    private fun waitUntilUsable() {
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        var waited = false
        while (power?.isInteractive == false || keyguard?.isKeyguardLocked == true) {
            waited = true
            Thread.sleep(1_000)
        }
        if (waited) Thread.sleep(1_500)
    }

    // ---------- Sarcini ----------

    private fun doForceStop(packageName: String) {
        if (!openAppInfo(packageName)) return
        val button = waitFor(4_000) { findExact(FORCE_STOP) }
        if (button == null) {
            back()
            return
        }
        val target = clickableOf(button)
        if (target == null || !target.isEnabled) {
            back() // aplicația e deja oprită
            return
        }
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val confirm = waitFor(3_000) {
            findById("android:id/button1") ?: findExact(CONFIRM, exclude = button)
        }
        confirm?.let { clickableOf(it)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        Thread.sleep(500)
        back()
    }

    private fun doBattery(packageName: String, restricted: Boolean) {
        if (!openAppInfo(packageName)) return
        var battery: AccessibilityNodeInfo? = null
        for (attempt in 0 until 5) {
            battery = waitFor(1_200) { findExact(BATTERY) }
            if (battery != null) break
            scrollForward()
            Thread.sleep(500)
        }
        if (battery == null) {
            back()
            return
        }
        clickableOf(battery)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val option = waitFor(4_000) { findExact(if (restricted) RESTRICTED else OPTIMIZED) }
        if (option != null) {
            clickableOf(option)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Thread.sleep(600)
        }
        back()
        Thread.sleep(400)
        back()
    }

    // ---------- Ajutoare ----------

    /** Deschide pagina aplicației și verifică să fie chiar aplicația cerută. */
    private fun openAppInfo(packageName: String): Boolean {
        val label = appLabel(packageName)
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        try {
            startActivity(intent)
        } catch (e: Exception) {
            return false
        }
        if (label == null) {
            Thread.sleep(1_200)
            return true
        }
        val ok = waitFor(4_000) { findExact(listOf(label)) } != null
        if (!ok) back()
        return ok
    }

    private fun appLabel(packageName: String): String? = try {
        val pm = packageManager
        pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString().trim().ifEmpty { null }
    } catch (e: Exception) {
        null
    }

    private fun settingsRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { roots += it }
        try {
            windows.forEach { w -> w.root?.let { roots += it } }
        } catch (e: Exception) {
            // unele versiuni nu dau lista de ferestre
        }
        return roots.filter { it.packageName?.toString()?.contains("settings", ignoreCase = true) == true }
    }

    private fun findExact(texts: List<String>, exclude: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
        for (root in settingsRoots()) {
            for (text in texts) {
                val match = root.findAccessibilityNodeInfosByText(text).firstOrNull { node ->
                    val shown = (node.text ?: node.contentDescription)?.toString()?.trim()
                    shown != null && shown.equals(text, ignoreCase = true) && node != exclude
                }
                if (match != null) return match
            }
        }
        return null
    }

    private fun findById(id: String): AccessibilityNodeInfo? =
        settingsRoots().firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId(id).firstOrNull() }

    private fun clickableOf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && !current.isClickable && depth < 8) {
            current = current.parent
            depth++
        }
        return if (current?.isClickable == true) current else null
    }

    private fun scrollForward() {
        for (root in settingsRoots()) {
            val scrollable = findScrollable(root, 0)
            if (scrollable != null) {
                scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                return
            }
        }
    }

    private fun findScrollable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        if (depth > 12) return null
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findScrollable(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun back() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun <T> waitFor(timeoutMs: Long, block: () -> T?): T? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(150)
        }
        return null
    }
}
