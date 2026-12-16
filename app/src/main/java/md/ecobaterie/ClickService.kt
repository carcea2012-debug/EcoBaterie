package md.ecobaterie

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.graphics.Bitmap
import android.view.Display
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

        private const val NOTIFY_CHANNEL = "auto_click_done"
        private const val NOTIFY_ID = 3001
    }

    private val queue = LinkedBlockingQueue<ClickTask>()
    private val queued: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private var worker: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private var cover: View? = null
    private var coverText: TextView? = null
    private var coverImage: Bitmap? = null
    private var pulse: ObjectAnimator? = null

    // Folosite doar din firul de lucru:
    private var coverShown = false
    private val doneStopped = mutableListOf<String>()
    private val doneBattery = mutableListOf<String>()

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

    /**
     * Capturează ecranul curent (Android 11+), ca acoperirea să arate exact ce vedeai.
     * Întoarce null dacă nu se poate (Android mai vechi sau aplicație protejată).
     */
    private fun captureScreen(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var result: Bitmap? = null
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        try {
                            val buffer = screenshot.hardwareBuffer
                            result = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                            buffer.close()
                        } catch (e: Exception) {
                            result = null
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                },
            )
        } catch (e: Exception) {
            return null
        }
        latch.await(1_000, TimeUnit.MILLISECONDS)
        return result
    }

    private fun pulsingDot(): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#8CD99B"))
        }
        pulse = ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0.2f).apply {
            duration = 600
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    /**
     * Acoperă Setările cât lucrează auto-click-ul. Cu [shot]: imaginea înghețată a ecranului tău
     * și un punct verde mic în colț (pare că nu se întâmplă nimic). Fără: ecran negru cu text.
     */
    private fun showCover(text: String, shot: Bitmap?) {
        main.post {
            if (cover == null) {
                try {
                    val layout: View = if (shot != null) {
                        FrameLayout(this).apply {
                            setBackgroundColor(Color.BLACK)
                            addView(
                                ImageView(this@ClickService).apply {
                                    setImageBitmap(shot)
                                    scaleType = ImageView.ScaleType.FIT_XY
                                },
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                ),
                            )
                            addView(
                                pulsingDot(),
                                FrameLayout.LayoutParams(dp(10f), dp(10f), Gravity.TOP or Gravity.END).apply {
                                    topMargin = dp(40f)
                                    marginEnd = dp(14f)
                                },
                            )
                        }.also { coverImage = shot }
                    } else {
                        val label = TextView(this).apply {
                            setTextColor(Color.parseColor("#E6E6E6"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                            gravity = Gravity.CENTER
                        }
                        coverText = label
                        LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            setBackgroundColor(Color.BLACK)
                            addView(pulsingDot(), LinearLayout.LayoutParams(dp(18f), dp(18f)))
                            addView(
                                label,
                                LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                ).apply { topMargin = dp(16f) },
                            )
                        }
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
                    cover = layout
                } catch (e: Exception) {
                    pulse?.cancel()
                    pulse = null
                    cover = null
                    coverText = null
                    coverImage = null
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
            coverImage?.recycle()
            coverImage = null
        }
    }

    /** Rezultatul ajunge discret în bara de notificări. */
    @SuppressLint("MissingPermission")
    private fun notifyDone() {
        if (doneStopped.isEmpty() && doneBattery.isEmpty()) return
        val parts = mutableListOf<String>()
        if (doneStopped.isNotEmpty()) parts += "Oprite: " + doneStopped.joinToString(", ")
        if (doneBattery.isNotEmpty()) parts += doneBattery.joinToString(", ")
        doneStopped.clear()
        doneBattery.clear()

        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(NOTIFY_CHANNEL, "Auto-click: rezultat", NotificationManager.IMPORTANCE_LOW)
        )
        val text = parts.joinToString(" · ")
        val notification = NotificationCompat.Builder(this, NOTIFY_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_battery)
            .setContentTitle("EcoBaterie a lucrat")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setTimeoutAfter(60_000)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFY_ID, notification)
        } catch (e: SecurityException) {
            // fără permisiune de notificări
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
                val text = when (task) {
                    is ClickTask.ForceStop -> "Opresc $name…"
                    is ClickTask.Battery -> if (task.restricted) "Pun $name pe Restricted…" else "Pun $name pe Optimized…"
                }
                if (!coverShown) {
                    // O singură captură pe tot lotul; acoperirea apare înainte de Setări.
                    showCover(text, captureScreen())
                    coverShown = true
                    Thread.sleep(250)
                } else {
                    showCover(text, null)
                }
                when (task) {
                    is ClickTask.ForceStop -> if (doForceStop(task.packageName)) doneStopped += name
                    is ClickTask.Battery -> if (doBattery(task.packageName, task.restricted)) {
                        doneBattery += "$name → " + if (task.restricted) "Restricted" else "Optimized"
                    }
                }
                Thread.sleep(400)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                // O sarcină eșuată nu le blochează pe celelalte.
            } finally {
                queued.remove(task.key)
                if (queue.isEmpty()) {
                    hideCover()
                    coverShown = false
                    notifyDone()
                }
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

    /** Întoarce true dacă aplicația a fost oprită (sau era deja oprită). */
    private fun doForceStop(packageName: String): Boolean {
        if (!openAppInfo(packageName)) return false
        val button = waitFor(4_000) { findExact(FORCE_STOP) }
        if (button == null) {
            back()
            return false
        }
        val target = clickableOf(button)
        if (target == null || !target.isEnabled) {
            back() // aplicația e deja oprită
            return false
        }
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val confirm = waitFor(3_000) {
            findById("android:id/button1") ?: findExact(CONFIRM, exclude = button)
        }
        val ok = confirm?.let { clickableOf(it)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) } == true
        Thread.sleep(500)
        back()
        return ok
    }

    /** Întoarce true dacă opțiunea din pagina Battery a fost apăsată. */
    private fun doBattery(packageName: String, restricted: Boolean): Boolean {
        if (!openAppInfo(packageName)) return false
        var battery: AccessibilityNodeInfo? = null
        for (attempt in 0 until 5) {
            battery = waitFor(1_200) { findExact(BATTERY) }
            if (battery != null) break
            scrollForward()
            Thread.sleep(500)
        }
        if (battery == null) {
            back()
            return false
        }
        clickableOf(battery)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val option = waitFor(4_000) { findExact(if (restricted) RESTRICTED else OPTIMIZED) }
        var ok = false
        if (option != null) {
            ok = clickableOf(option)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            Thread.sleep(600)
        }
        back()
        Thread.sleep(400)
        back()
        return ok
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
