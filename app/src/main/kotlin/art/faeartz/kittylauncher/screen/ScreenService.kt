package art.faeartz.kittylauncher.screen

import art.faeartz.kittylauncher.ui.tr
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.purr.Area
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Augen und Finger von `purr screen`. Android bindet den Dienst nur, wenn der Mensch ihn in den Bedienungshilfen
 * einschaltet; die Komponente gibt es überhaupt erst, wenn der purr-Bereich "screen" an ist. Sammelt nichts von
 * allein: gelesen wird nur auf einen Befehl hin, und nur, was [ScreenRules] erlauben.
 */
class ScreenService : AccessibilityService() {
    private val app get() = application as KittyApp
    private val main = Handler(Looper.getMainLooper())
    @Volatile var lastChange = 0L; private set

    override fun onServiceConnected() {
        // Bereich inzwischen aus: nicht heimlich weiterlaufen
        if (!app.purrPrefs.allowed(Area.SCREEN)) { disableSelf(); return }
        instance = this
    }
    override fun onUnbind(intent: Intent?): Boolean { gone(); return super.onUnbind(intent) }
    override fun onDestroy() { gone(); super.onDestroy() }
    private fun gone() { if (instance === this) instance = null; hideBar() }
    override fun onInterrupt() {}
    /** Nur der Zeitpunkt: damit nach einem Tippen abgewartet werden kann, bis sich die App beruhigt. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { lastChange = SystemClock.uptimeMillis() }

    val locked get() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun windowList(): List<Win> = windows.map { w ->
        val r = Rect(); w.getBoundsInScreen(r)
        Win(w.root?.packageName?.toString(), w.layer, r.box())
    }

    /** Oberstes Fenster einer App, in dem gerade gearbeitet wird. */
    fun front(): AccessibilityNodeInfo? = rootInActiveWindow

    // ---- Finger ----

    suspend fun gesture(points: List<Pair<Int, Int>>, ms: Long): Boolean = suspendCancellableCoroutine { c ->
        val path = Path().apply {
            moveTo(points[0].first.toFloat(), points[0].second.toFloat())
            points.drop(1).forEach { lineTo(it.first.toFloat(), it.second.toFloat()) }
        }
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { if (c.isActive) c.resume(true) }
            override fun onCancelled(g: GestureDescription?) { if (c.isActive) c.resume(false) }
        }, null)
        if (!ok && c.isActive) c.resume(false)
    }

    fun setText(n: AccessibilityNodeInfo, text: String) = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })

    // ---- Augen ----

    /** Bildschirmfoto, in dem alles schwarz ist, was nicht freigegeben ist. Fehlercode als Text, wenn es nicht geht. */
    suspend fun shot(rules: ScreenRules): Result<Bitmap> {
        if (Build.VERSION.SDK_INT < 30) return Result.failure(Exception(tr("screenshots need android 11")))
        return withoutBar { photo(rules) }
    }

    @androidx.annotation.RequiresApi(30)
    private suspend fun photo(rules: ScreenRules): Result<Bitmap> {
        val before = windowList()
        val full = suspendCancellableCoroutine<Result<Bitmap>> { c ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(s: ScreenshotResult) {
                    val b = Bitmap.wrapHardwareBuffer(s.hardwareBuffer, s.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    s.hardwareBuffer.close()
                    if (c.isActive) c.resume(if (b != null) Result.success(b) else Result.failure(Exception(tr("screenshot is empty"))))
                }
                override fun onFailure(code: Int) { if (c.isActive) c.resume(Result.failure(Exception(if (code == 3) tr("too fast, wait a second") else tr("android refused (code {})", code)))) }
            })
        }.getOrElse { return Result.failure(it) }
        // Hat sich beim Fotografieren ein Fenster davorgeschoben, passt die Maske nicht mehr zum Bild
        val after = windowList()
        if (before != after) return Result.failure(Exception(tr("the screen changed, try again")))
        val out = Bitmap.createBitmap(full.width, full.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.BLACK)
        val black = android.graphics.Paint().apply { color = android.graphics.Color.BLACK }
        val screen = Box(0, 0, full.width, full.height)
        for ((box, show) in rules.mask(after)) {
            val r = box.intersect(screen).takeIf { !it.empty }?.let { Rect(it.left, it.top, it.right, it.bottom) } ?: continue
            if (show) canvas.drawBitmap(full, r, r, null) else canvas.drawRect(r, black)
        }
        return Result.success(out)
    }

    // ---- Anzeige mit Stopp ----

    private var bar: TextView? = null
    private val hide = Runnable { hideBar() }

    /** Nach jedem Befehl: zeigt, dass gesteuert wird, und verschwindet, wenn eine Weile nichts mehr kommt. */
    fun showBar() = main.post {
        main.removeCallbacks(hide)
        main.postDelayed(hide, 20_000)
        if (bar != null) return@post
        val d = resources.displayMetrics.density
        val v = TextView(this).apply {
            text = tr("● linux is using your screen   ✕ stop")
            setTextColor(Palette.theme.background or Palette.OPAQUE)
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 13f
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Palette.theme.second or Palette.OPAQUE); cornerRadius = 22 * d }
            setOnClickListener {
                turnOff(app)
                android.widget.Toast.makeText(app, tr("stopped. screen control is off until you switch it on again"), android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        p.y = (6 * d).toInt()
        runCatching { getSystemService(WindowManager::class.java).addView(v, p); bar = v }
    }.let {}

    /** Fürs Foto kurz weg, sonst fehlt darin der obere Rand der App. Geht sie nicht rechtzeitig, bleibt die Stelle schwarz. */
    private suspend fun <T> withoutBar(work: suspend () -> T): T {
        val v = withContext(Dispatchers.Main) { bar?.also { it.visibility = View.INVISIBLE } } ?: return work()
        try {
            val end = SystemClock.uptimeMillis() + 600
            while (SystemClock.uptimeMillis() < end && barListed()) delay(30)
            // Aus der Fensterliste ist sie etwas früher verschwunden als vom Bildschirm
            delay(60)
            return work()
        } finally { main.post { v.visibility = View.VISIBLE } }
    }

    private fun barListed() = windows.any { w ->
        w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && w.root?.packageName.let { it == null || it == packageName }
    }

    private fun hideBar() {
        main.removeCallbacks(hide)
        bar?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        bar = null
    }

    companion object {
        @Volatile var instance: ScreenService? = null; private set

        fun Rect.box() = Box(left, top, right, bottom)

        /** Der Dienst taucht in den Bedienungshilfen nur auf, solange der Bereich an ist. */
        fun setAvailable(context: Context, on: Boolean) = context.packageManager.setComponentEnabledSetting(
            ComponentName(context, ScreenService::class.java),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP)

        fun turnOff(app: KittyApp) {
            app.purrPrefs.setArea(Area.SCREEN, false)
            instance?.disableSelf()
            setAvailable(app, false)
        }
    }
}
