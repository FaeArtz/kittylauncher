package art.faeartz.kittylauncher.wayland

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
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
 * Finger → Maus (Tippen = Linksklick, lange drücken = Rechtsklick, ziehen = scrollen),
 * echte Maus und Hardware-Tastatur direkt, Bildschirmtastatur als Text.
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

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                if (text.isNotEmpty()) text(text.toString())
                return true
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int) = commitText(text, newCursorPosition)

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceAtLeast(1)) { tap(Evdev.KEY_BACKSPACE) }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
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
    private var longFired = false
    private val longRunnable = Runnable {
        if (!scrolling) {
            longFired = true
            click(art.faeartz.kittylauncher.wayland.LinuxWindowActivity.BTN_RIGHT)
        }
    }

    private fun motion(x: Float, y: Float) = Native.waylandPointer(windowId, x.toDouble(), y.toDouble())

    private fun click(button: Int) {
        Native.waylandButton(windowId, button, true)
        Native.waylandButton(windowId, button, false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) return mouse(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                scrolling = false; longFired = false
                motion(e.x, e.y)
                postDelayed(longRunnable, longPress)
            }
            MotionEvent.ACTION_MOVE -> {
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
                if (!scrolling && !longFired) {
                    performClick()
                    click(LinuxWindowActivity.BTN_LEFT)
                }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longRunnable)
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
