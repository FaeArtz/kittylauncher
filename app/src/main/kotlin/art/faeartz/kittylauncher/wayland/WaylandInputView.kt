package art.faeartz.kittylauncher.wayland

import android.annotation.SuppressLint
import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import art.faeartz.kittylauncher.Native
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Liegt durchsichtig über der Surface eines Linux-Fensters und übersetzt Eingaben:
 * Finger → Maus (Tippen = Linksklick, ziehen = scrollen, lange drücken und ziehen = markieren
 * bzw. ziehen mit gedrückter Taste, lange drücken und loslassen = Rechtsklick),
 * echte Maus und Hardware-Tastatur direkt, Bildschirmtastatur als Text. Ab zwei Fingern gehen sie als Finger an
 * die App (zoomen, drehen, siehe [TouchRouter]).
 */
@SuppressLint("ViewConstructor")
class WaylandInputView(context: Context, private val windowId: Int, private val scale: () -> Int) : View(context) {

    /** Klebende Modifier aus der Leiste, gelten für die nächste Taste oder das nächste Zeichen. */
    var stickyCtrl = false
    var stickyAlt = false
    var onModsConsumed: () -> Unit = {}

    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPress = ViewConfiguration.getLongPressTimeout().toLong()

    init {
        defaultFocusHighlightEnabled = false // sonst grauer Schleier über dem Fenster nach einer echten Taste
        isFocusable = true
        isFocusableInTouchMode = true
    }

    // ---- Tastatur ----

    private fun withMods(action: () -> Unit) {
        val ctrl = stickyCtrl
        val alt = stickyAlt
        if (ctrl) Native.waylandKey(Evdev.KEY_LEFTCTRL, true)
        if (alt) Native.waylandKey(Evdev.KEY_LEFTALT, true)
        action()
        if (alt) Native.waylandKey(Evdev.KEY_LEFTALT, false)
        if (ctrl) Native.waylandKey(Evdev.KEY_LEFTCTRL, false)
        if (ctrl || alt) {
            stickyCtrl = false
            stickyAlt = false
            onModsConsumed()
        }
    }

    fun tap(evdev: Int) = withMods {
        Native.waylandKey(evdev, true)
        Native.waylandKey(evdev, false)
    }

    fun text(text: String) = withMods { Native.waylandText(text) }

    fun toggleKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return
        requestFocus()
        val insets = rootWindowInsets?.let { androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(it, this) }
        if (insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true) {
            imm.hideSoftInputFromWindow(windowToken, 0)
        } else {
            imm.showSoftInput(this, 0)
        }
    }

    /** Tastatur an- oder abgesteckt: der Bildschirmtastatur das passende Feld neu melden. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
    }

    override fun onCheckIsTextEditor() = true

    /** Entwurf, den die Tastatur gerade schreibt und der in Linux schon getippt ist. */
    private var composing = ""

    private fun applyComposing(new: String) {
        val step = Composing.diff(composing, new)
        repeat(step.backspaces) { tap(Evdev.KEY_BACKSPACE) }
        if (step.insert.isNotEmpty()) text(step.insert)
        composing = new
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        // Kein Passwortfeld (sonst sperren Tastaturen Emoji), aber ohne Vorschläge und Autokorrektur
        outAttrs.inputType = art.faeartz.kittylauncher.ui.KeyboardType.raw(context)
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        composing = ""
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                applyComposing(text.toString())
                composing = ""
                return true
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                applyComposing(text.toString())
                return true
            }

            override fun finishComposingText(): Boolean {
                composing = ""
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                composing = ""
                repeat(beforeLength.coerceAtLeast(1)) { tap(Evdev.KEY_BACKSPACE) }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (composing.isNotEmpty()) composing = ""
                key(event)
                return true
            }
        }
    }

    private fun key(event: KeyEvent): Boolean {
        val virtual = event.device?.isVirtual != false
        val code = Evdev.of(event.keyCode, event.scanCode, virtual) ?: return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                if (stickyCtrl || stickyAlt) withMods { Native.waylandKey(code, true) } else Native.waylandKey(code, true)
            }
            KeyEvent.ACTION_UP -> Native.waylandKey(code, false)
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Zurück und Lautstärke bleiben bei Android
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(event)
        return key(event) || super.dispatchKeyEvent(event)
    }

    // ---- Finger als Maus ----

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var lastX = 0f
    private var scrolling = false
    /** Lange gedrückt, noch nicht bewegt: loslassen = Rechtsklick, bewegen = markieren. */
    private var armed = false
    /** Linke Taste gedrückt, der Finger zieht (Text markieren, Dinge verschieben). */
    private var dragging = false
    private val longRunnable = Runnable {
        if (!scrolling) {
            armed = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private val router = TouchRouter(object : TouchSink {
        override fun down(slot: Int, x: Float, y: Float) = Native.waylandTouchDown(windowId, slot, x.toDouble(), y.toDouble())
        override fun motion(slot: Int, x: Float, y: Float) = Native.waylandTouchMotion(windowId, slot, x.toDouble(), y.toDouble())
        override fun up(slot: Int) = Native.waylandTouchUp(slot)
        override fun frame() = Native.waylandTouchFrame()
        override fun cancel() = Native.waylandTouchCancel()
        override fun dropMouse() = dropMouseGesture()
    })

    /** Schon der erste Finger geht als Finger an die App, statt Maus zu sein. */
    var directTouch by router::direct

    private fun dropMouseGesture() {
        removeCallbacks(longRunnable)
        if (dragging) Native.waylandButton(windowId, LinuxWindowActivity.BTN_LEFT, false)
        armed = false; dragging = false; scrolling = false
    }

    private fun fingers(e: MotionEvent) = (0 until e.pointerCount).map { TouchRouter.Finger(e.getPointerId(it), e.getX(it), e.getY(it)) }

    private fun routed(e: MotionEvent): Boolean = when (e.actionMasked) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> router.down(fingers(e))
        MotionEvent.ACTION_MOVE -> router.move(fingers(e))
        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> router.up(e.getPointerId(e.actionIndex))
        MotionEvent.ACTION_CANCEL -> router.cancel()
        else -> false
    }

    private fun motion(x: Float, y: Float) = Native.waylandPointer(windowId, x.toDouble(), y.toDouble())

    private fun click(button: Int) {
        Native.waylandButton(windowId, button, true)
        Native.waylandButton(windowId, button, false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) return mouse(e)
        if (routed(e)) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                scrolling = false; armed = false; dragging = false
                motion(e.x, e.y)
                postDelayed(longRunnable, longPress)
            }
            MotionEvent.ACTION_MOVE -> {
                if (armed && !dragging && hypot(e.x - downX, e.y - downY) > slop) {
                    // Am Startpunkt drücken, dann mit dem Finger mitziehen
                    dragging = true
                    Native.waylandButton(windowId, LinuxWindowActivity.BTN_LEFT, true)
                }
                if (dragging) {
                    motion(e.x, e.y)
                    return true
                }
                if (armed) return true
                if (!scrolling && hypot(e.x - downX, e.y - downY) > slop) {
                    scrolling = true
                    removeCallbacks(longRunnable)
                }
                if (scrolling) {
                    val s = scale().toDouble()
                    // Finger nach oben = Inhalt nach oben = vorwärts scrollen (positiver Wert)
                    Native.waylandScroll(-(e.x - lastX) / s, -(e.y - lastY) / s)
                    lastX = e.x; lastY = e.y
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRunnable)
                when {
                    dragging -> Native.waylandButton(windowId, LinuxWindowActivity.BTN_LEFT, false)
                    armed -> click(LinuxWindowActivity.BTN_RIGHT)
                    !scrolling -> {
                        performClick()
                        click(LinuxWindowActivity.BTN_LEFT)
                    }
                }
                armed = false; dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                dropMouseGesture()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun mouse(e: MotionEvent): Boolean {
        motion(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> button(e.actionButton, true)
            MotionEvent.ACTION_BUTTON_RELEASE -> button(e.actionButton, false)
        }
        return true
    }

    private fun button(android: Int, pressed: Boolean) {
        val b = when (android) {
            MotionEvent.BUTTON_PRIMARY -> LinuxWindowActivity.BTN_LEFT
            MotionEvent.BUTTON_SECONDARY -> LinuxWindowActivity.BTN_RIGHT
            MotionEvent.BUTTON_TERTIARY -> LinuxWindowActivity.BTN_MIDDLE
            else -> return
        }
        Native.waylandButton(windowId, b, pressed)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.onGenericMotionEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER -> motion(e.x, e.y)
            MotionEvent.ACTION_SCROLL -> {
                // Mausrad: eine Raste ≈ 15 logische Pixel, wie libinput
                val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val h = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (abs(v) + abs(h) > 0) Native.waylandScroll(-h * 15.0, -v * 15.0)
            }
            else -> return super.onGenericMotionEvent(e)
        }
        return true
    }
}
