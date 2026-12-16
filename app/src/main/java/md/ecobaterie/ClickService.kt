package md.ecobaterie

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

sealed class ClickTask(val key: String, val packageName: String) {
    class ForceStop(packageName: String) : ClickTask("stop:$packageName", packageName)
    class Battery(packageName: String, val restricted: Boolean) : ClickTask("battery:$packageName", packageName)
}

/** Cercul verde din jurul camerei, cât lucrează auto-click-ul. */
private class CameraRingView(context: Context, private val stroke: Float) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = Color.parseColor("#8CD99B")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = min(width, height) / 2f - stroke
        canvas.drawCircle(width / 2f, height / 2f, radius, fill)
        canvas.drawCircle(width / 2f, height / 2f, radius, ring)
    }
}

/**
 * Auto-click: deschide pagina aplicației din Setări și apasă în locul tău
 * „Force stop” sau „Battery → Restricted”, apoi o închide.
 *
 * Pagina se deschide, dacă telefonul permite, ca pop-up mic sus, lângă cameră; zona lui e
 * acoperită cu imaginea a ce era acolo, iar restul ecranului rămâne liber. Dacă telefonul
 * refuză pop-up-ul, tot ecranul e acoperit cu imaginea înghețată. Un cerc verde în jurul
 * camerei arată că lucrează. Nu citește nimic din alte aplicații; caută doar butoanele din Setări.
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
        private val CLOSE = listOf("Close", "Închide", "Închidere", "Закрыть")
        private val NAV_UP = listOf(
            "Navigate up", "Back", "Înapoi", "Navigare în sus", "Navigați în sus", "Перейти вверх", "Назад",
        )

        private const val NOTIFY_CHANNEL = "auto_click_done"
        private const val NOTIFY_ID = 3001

        private const val POPUP_UNKNOWN = -1
        private const val POPUP_REFUSED = 0
        private const val POPUP_WORKS = 1
        private const val RETRY_POPUP_MS = 6L * 60 * 60 * 1000
    }

    private val queue = LinkedBlockingQueue<ClickTask>()
    private val queued: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private var worker: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    // Ferestrele noastre (folosite doar pe firul principal):
    private var cover: View? = null
    private var coverImageView: ImageView? = null
    private var coverText: TextView? = null
    private var ring: View? = null
    private var ringPulse: ObjectAnimator? = null

    // Starea lotului curent (folosită doar din firul de lucru):
    private var coverShown = false
    private var batchShot: Bitmap? = null
    private var coverRect: Rect? = null // null = tot ecranul
    private var popupMode = false
    private val doneStopped = mutableListOf<String>()
    private val doneBattery = mutableListOf<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        worker = thread(name = "eco-auto-click", isDaemon = true) { loop() }
        if (Prefs(this).floatButton) setFloatingButton(true)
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
        hideOverlays(null)
        setFloatingButton(false)
    }

    // ---------- Butonul rotund „Force stop” de pe ecran ----------

    private var floatView: View? = null

    /** Arată sau ascunde butonul (apelat și din ecranul Control automat). */
    fun setFloatingButton(show: Boolean) {
        main.post { if (show) showFloatingButton() else hideFloatingButton() }
    }

    private fun showFloatingButton() {
        if (floatView != null) return
        val wm = windowManager() ?: return
        val size = dp(54f)
        val button = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E53935"))
                setStroke(dp(2f), Color.WHITE)
            }
            elevation = dp(6f).toFloat()
            alpha = 0.9f
            // pătrat alb „stop” în mijloc
            addView(
                View(this@ClickService).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(3f).toFloat()
                        setColor(Color.WHITE)
                    }
                },
                FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER),
            )
            contentDescription = "Force stop aplicația din față"
        }
        val screen = screenBounds()
        val prefs = Prefs(this)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.floatX >= 0) prefs.floatX else screen.width() - size - dp(12f)
            y = if (prefs.floatY >= 0) prefs.floatY else (screen.height() * 0.72f).toInt()
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        params.x = (startX + dx).toInt().coerceIn(0, max(0, screen.width() - size))
                        params.y = (startY + dy).toInt().coerceIn(0, max(0, screen.height() - size))
                        try {
                            wm.updateViewLayout(view, params)
                        } catch (e: Exception) {
                            // butonul a fost scos
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.floatX = params.x
                        prefs.floatY = params.y
                    } else {
                        view.performClick()
                        onFloatingButtonTap()
                    }
                    true
                }
                else -> false
            }
        }
        try {
            wm.addView(button, params)
            floatView = button
        } catch (e: Exception) {
            floatView = null
        }
    }

    private fun hideFloatingButton() {
        floatView?.let {
            try {
                windowManager()?.removeView(it)
            } catch (e: Exception) {
                // deja scos
            }
        }
        floatView = null
    }

    /** Oprește aplicația din față: te duce pe ecranul de start și o oprește pe ascuns. */
    private fun onFloatingButtonTap() {
        val pkg = rootInActiveWindow?.packageName?.toString()
        if (pkg == null || pkg in AppControl.protectedPackages(this)) {
            Toast.makeText(this, "Deschide aplicația pe care vrei s-o oprești, apoi apasă butonul.", Toast.LENGTH_SHORT).show()
            return
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        enqueue(ClickTask.ForceStop(pkg))
    }

    /** Pune o sarcină la coadă (fără dubluri). */
    fun enqueue(task: ClickTask): Boolean {
        if (!queued.add(task.key)) return true
        return queue.offer(task)
    }

    // ---------- Bucla de lucru ----------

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
                val perApp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && popupState() == POPUP_WORKS
                if (perApp) {
                    // Pop-up: imagine proaspătă doar peste zona pop-up-ului, pentru fiecare aplicație,
                    // scoasă imediat după; între aplicații vezi ecranul real.
                    if (coverShown) {
                        hideCover(batchShot)
                        batchShot = null
                        coverShown = false
                        Thread.sleep(150)
                    }
                    showRing()
                    val shot = captureScreen()
                    batchShot = shot
                    coverRect = if (shot != null) coverAround(savedPopupBounds() ?: popupRequestRect()) else null
                    showCover(coverRect, shot, text)
                    coverShown = true
                    Thread.sleep(200)
                } else if (!coverShown) {
                    // Tot ecranul: o singură acoperire pe tot lotul (oricum nu poți atinge nimic).
                    val shot = captureScreen()
                    batchShot = shot
                    coverRect = null
                    showCover(null, shot, text)
                    showRing()
                    coverShown = true
                    Thread.sleep(250)
                } else {
                    updateCoverText(text)
                }
                when (task) {
                    is ClickTask.ForceStop -> if (doForceStop(task.packageName)) doneStopped += name
                    is ClickTask.Battery -> if (doBattery(task.packageName, task.restricted)) {
                        doneBattery += "$name → " + if (task.restricted) "Restricted" else "Optimized"
                    }
                }
                if (perApp && coverShown) {
                    hideCover(batchShot)
                    batchShot = null
                    coverShown = false
                }
                Thread.sleep(400)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                // O sarcină eșuată nu le blochează pe celelalte.
            } finally {
                queued.remove(task.key)
                if (queue.isEmpty()) {
                    hideOverlays(batchShot)
                    batchShot = null
                    coverRect = null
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

    // ---------- Pop-up: dacă telefonul îl acceptă (ținem minte rezultatul) ----------

    private fun clickPrefs() = getSharedPreferences("auto_click", Context.MODE_PRIVATE)

    private fun popupState(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return POPUP_REFUSED
        val prefs = clickPrefs()
        val state = prefs.getInt("popup", POPUP_UNKNOWN)
        // Dacă a fost refuzat, reîncercăm din când în când (poate ai pornit între timp opțiunea).
        if (state == POPUP_REFUSED && System.currentTimeMillis() - prefs.getLong("popup_at", 0L) > RETRY_POPUP_MS) {
            return POPUP_UNKNOWN
        }
        return state
    }

    private fun savedPopupBounds(): Rect? =
        clickPrefs().getString("popup_bounds", null)?.let { Rect.unflattenFromString(it) }

    private fun savePopupBounds(bounds: Rect) {
        clickPrefs().edit().putString("popup_bounds", bounds.flattenToString()).apply()
    }

    private fun savePopupState(state: Int) {
        clickPrefs().edit().putInt("popup", state).putLong("popup_at", System.currentTimeMillis()).apply()
    }

    private fun windowManager(): WindowManager? = getSystemService(WindowManager::class.java)

    private fun screenBounds(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager()?.let { return Rect(it.maximumWindowMetrics.bounds) }
        }
        val metrics = resources.displayMetrics
        return Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    /** Zona camerei frontale (decupajul din ecran), sau o estimare sus la mijloc. */
    private fun cameraRect(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val cutout = windowManager()?.maximumWindowMetrics?.windowInsets?.displayCutout
                cutout?.boundingRects?.firstOrNull { it.top < dp(120f) && !it.isEmpty }?.let { return Rect(it) }
            } catch (e: Exception) {
                // fără informații despre decupaj
            }
        }
        val centerX = screenBounds().width() / 2
        val radius = dp(12f)
        return Rect(centerX - radius, dp(12f), centerX + radius, dp(12f) + 2 * radius)
    }

    /** Unde cerem pop-up-ul: mic, sus la mijloc, chiar sub cameră. */
    private fun popupRequestRect(): Rect {
        val screen = screenBounds()
        val width = (screen.width() * 0.36f).toInt()
        val height = (screen.height() * 0.22f).toInt()
        val left = (screen.width() - width) / 2
        val top = cameraRect().bottom + dp(12f)
        return Rect(left, top, left + width, top + height)
    }

    /** Zona acoperită: pop-up-ul plus o margine (bara lui de titlu, ajustările sistemului). */
    private fun coverAround(rect: Rect): Rect {
        val screen = screenBounds()
        val marginX = (rect.width() * 0.15f).toInt()
        val marginY = (rect.height() * 0.15f).toInt() + dp(24f)
        val result = Rect(rect.left - marginX, rect.top - marginY, rect.right + marginX, rect.bottom + marginY)
        if (!result.intersect(screen)) return Rect(screen)
        return result
    }

    private fun settingsWindowBounds(): Rect? = try {
        windows.firstOrNull { w ->
            w.root?.packageName?.toString()?.contains("settings", ignoreCase = true) == true
        }?.let { w -> Rect().also { w.getBoundsInScreen(it) } }
    } catch (e: Exception) {
        null
    }

    // ---------- Acoperirea și cercul ----------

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

    private fun overlayParams(rect: Rect?, touchable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val params = WindowManager.LayoutParams(
            rect?.width() ?: WindowManager.LayoutParams.MATCH_PARENT,
            rect?.height() ?: WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            if (touchable) PixelFormat.OPAQUE else PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = rect?.left ?: 0
        params.y = rect?.top ?: 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return params
    }

    /** Partea din captură care corespunde zonei acoperite. */
    private fun cropFor(shot: Bitmap, rect: Rect?): Bitmap {
        if (rect == null) return shot
        val area = Rect(rect)
        if (!area.intersect(0, 0, shot.width, shot.height) || area.isEmpty) return shot
        return Bitmap.createBitmap(shot, area.left, area.top, area.width(), area.height())
    }

    /**
     * [rect] = zona acoperită (null = tot ecranul). Cu [shot]: imaginea a ce era acolo,
     * deci nu se vede nimic schimbat. Fără captură: ecran negru cu un text scurt.
     */
    private fun showCover(rect: Rect?, shot: Bitmap?, text: String) {
        val message = text
        main.post {
            if (cover != null) return@post
            try {
                val view: View = if (shot != null) {
                    ImageView(this).apply {
                        setImageBitmap(cropFor(shot, rect))
                        scaleType = ImageView.ScaleType.FIT_XY
                        setBackgroundColor(Color.BLACK)
                    }.also { coverImageView = it }
                } else {
                    val label = TextView(this).apply {
                        setTextColor(Color.parseColor("#E6E6E6"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        gravity = Gravity.CENTER
                        this.text = message
                    }
                    coverText = label
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setBackgroundColor(Color.BLACK)
                        addView(
                            label,
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                    }
                }
                windowManager()?.addView(view, overlayParams(rect, touchable = true))
                cover = view
                // Cercul din jurul camerei rămâne mereu deasupra acoperirii.
                ring?.let { r ->
                    try {
                        val lp = r.layoutParams
                        windowManager()?.removeView(r)
                        windowManager()?.addView(r, lp)
                    } catch (e: Exception) {
                        // cercul a fost deja scos
                    }
                }
            } catch (e: Exception) {
                cover = null
                coverImageView = null
                coverText = null
            }
        }
    }

    private fun updateCoverText(text: String) {
        main.post { coverText?.text = text }
    }

    /** Mută acoperirea peste noua zonă (sau pe tot ecranul) și re-decupează imaginea. */
    private fun moveCover(rect: Rect?) {
        coverRect = rect
        val shot = batchShot
        main.post {
            val view = cover ?: return@post
            try {
                windowManager()?.updateViewLayout(view, overlayParams(rect, touchable = true))
                if (shot != null) coverImageView?.setImageBitmap(cropFor(shot, rect))
            } catch (e: Exception) {
                // fereastra a fost deja scoasă
            }
        }
    }

    private fun showRing() {
        val camera = cameraRect()
        main.post {
            if (ring != null) return@post
            try {
                val size = max(camera.width(), camera.height()) + 2 * dp(9f)
                val view = CameraRingView(this, dp(2.5f).toFloat().coerceAtLeast(3f))
                val area = Rect(
                    camera.centerX() - size / 2,
                    camera.centerY() - size / 2,
                    camera.centerX() - size / 2 + size,
                    camera.centerY() - size / 2 + size,
                )
                windowManager()?.addView(view, overlayParams(area, touchable = false))
                ringPulse = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.35f).apply {
                    duration = 600
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
                ring = view
            } catch (e: Exception) {
                ring = null
            }
        }
    }

    private fun hideCover(shot: Bitmap?) {
        main.post {
            cover?.let {
                try {
                    windowManager()?.removeView(it)
                } catch (e: Exception) {
                    // deja scoasă
                }
            }
            cover = null
            coverImageView = null
            coverText = null
            shot?.recycle()
        }
    }

    private fun hideRing() {
        main.post {
            ringPulse?.cancel()
            ringPulse = null
            ring?.let {
                try {
                    windowManager()?.removeView(it)
                } catch (e: Exception) {
                    // deja scos
                }
            }
            ring = null
        }
    }

    private fun hideOverlays(shot: Bitmap?) {
        hideCover(shot)
        hideRing()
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

    // ---------- Sarcini ----------

    /** Întoarce true dacă aplicația a fost oprită. */
    private fun doForceStop(packageName: String): Boolean {
        if (!openAppInfo(packageName)) return false
        val button = waitFor(4_000) { findExact(FORCE_STOP) }
        if (button == null) {
            closeSettings(1)
            return false
        }
        val target = clickableOf(button)
        if (target == null || !target.isEnabled) {
            closeSettings(1) // aplicația e deja oprită
            return false
        }
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val confirm = waitFor(3_000) {
            findById("android:id/button1") ?: findExact(CONFIRM, exclude = button)
        }
        val ok = confirm?.let { clickableOf(it)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) } == true
        Thread.sleep(500)
        closeSettings(1)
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
            closeSettings(1)
            return false
        }
        clickableOf(battery)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val option = waitFor(4_000) { findExact(if (restricted) RESTRICTED else OPTIMIZED) }
        var ok = false
        if (option != null) {
            if (isChecked(option)) {
                ok = true // era deja setată
            } else {
                ok = clickableOf(option)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                Thread.sleep(500)
            }
        }
        closeSettings(2)
        return ok
    }

    // ---------- Ajutoare ----------

    /**
     * Deschide pagina aplicației (ca pop-up mic lângă cameră, dacă telefonul permite)
     * și verifică să fie chiar aplicația cerută.
     */
    private fun openAppInfo(packageName: String): Boolean {
        val label = appLabel(packageName)
        val tryPopup = popupState() != POPUP_REFUSED
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_NO_ANIMATION or
            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        // Pop-up-ul cere o sarcină nouă; altfel curățăm sarcina Setărilor existentă.
        flags = flags or (if (tryPopup) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(flags)
        popupMode = false
        try {
            if (tryPopup) {
                val options = ActivityOptions.makeBasic().setLaunchBounds(popupRequestRect())
                startActivity(intent, options.toBundle())
            } else {
                startActivity(intent)
            }
        } catch (e: Exception) {
            return false
        }

        // Cât mai repede: aflăm unde a apărut fereastra și mutăm acoperirea peste ea.
        if (tryPopup) waitFor(1_500) { settingsWindowBounds()?.takeIf { !it.isEmpty } }?.let { handleBounds(it) }

        val ok = if (label == null) {
            Thread.sleep(1_200)
            true
        } else {
            waitFor(4_000) { findExact(listOf(label)) } != null
        }

        if (tryPopup) settingsWindowBounds()?.takeIf { !it.isEmpty }?.let { handleBounds(it) }
        if (!ok) closeSettings(1)
        return ok
    }

    /** Pop-up sau tot ecranul? Ținem minte și potrivim acoperirea. */
    private fun handleBounds(bounds: Rect) {
        val isPopup = bounds.height() < screenBounds().height() * 0.8f
        savePopupState(if (isPopup) POPUP_WORKS else POPUP_REFUSED)
        popupMode = isPopup
        if (isPopup) savePopupBounds(bounds)
        val covered = coverRect
        if (!isPopup && covered != null) {
            moveCover(null) // telefonul a deschis pe tot ecranul: acoperim tot
        } else if (isPopup && covered != null && !covered.contains(bounds)) {
            moveCover(coverAround(bounds))
        }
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

    /** Butonul radio de lângă opțiune e deja bifat? */
    private fun isChecked(option: AccessibilityNodeInfo): Boolean {
        if (option.isChecked) return true
        val row = clickableOf(option) ?: option.parent ?: return false
        if (row.isChecked) return true
        for (i in 0 until row.childCount) {
            val child = row.getChild(i) ?: continue
            if (child.isChecked) return true
            for (j in 0 until child.childCount) {
                if (child.getChild(j)?.isChecked == true) return true
            }
        }
        return false
    }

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

    /**
     * O pagină înapoi în Setări. În pop-up apăsăm săgeata „←” din pagină (merge oriunde ar fi
     * focusul, deci nu atinge aplicația ta); pe tot ecranul folosim „Înapoi” obișnuit.
     */
    private fun pageBack() {
        if (popupMode) {
            val up = findExact(NAV_UP)
            if (up != null && clickableOf(up)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        }
        val active = rootInActiveWindow?.packageName?.toString()
        if (active != null && active.contains("settings", ignoreCase = true)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } else {
            findExact(CLOSE)?.let { clickableOf(it)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
    }

    private fun popupWindowOpen(): Boolean {
        val bounds = settingsWindowBounds() ?: return false
        return !bounds.isEmpty && bounds.height() < screenBounds().height() * 0.8f
    }

    /** Închide paginile deschise de noi; în pop-up verifică să fi dispărut de tot. */
    private fun closeSettings(pages: Int) {
        repeat(pages) {
            pageBack()
            Thread.sleep(450)
        }
        if (popupMode) {
            var tries = 0
            while (tries < 3 && popupWindowOpen()) {
                pageBack()
                Thread.sleep(450)
                tries++
            }
        }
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
