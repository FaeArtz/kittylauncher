package art.faeartz.kittylauncher.wayland

import art.faeartz.kittylauncher.ui.tr
import android.app.ActivityManager
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.ui.Palette
import java.lang.ref.WeakReference

/** Ein Linux-Fenster als eigene Android-Task. Die Surface gehört dem Compositor, solange sie lebt. */
class LinuxWindowActivity : art.faeartz.kittylauncher.keys.KittyActivity(), SurfaceHolder.Callback {
    override val navigatesByGamepad get() = false
    private val app get() = application as KittyApp
    private var id = 0
    private lateinit var input: WaylandInputView
    private val ctrlLabel get() = keys.findViewWithTag<TextView>("ctrl")
    private val altLabel get() = keys.findViewWithTag<TextView>("alt")
    private lateinit var keys: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(EXTRA_ID, 0)
        if (id == 0 || id !in app.wayland.windows) {
            // Fenster gibt es nicht (mehr), z. B. nach Neustart des Prozesses aus den Recents
            finishAndRemoveTask()
            return
        }
        app.wayland.register(id, this)

        val surface = SurfaceView(this).apply { holder.addCallback(this@LinuxWindowActivity) }
        input = WaylandInputView(this, id) { LinuxService.scaleFor(resources.displayMetrics.density) }
        input.onModsConsumed = { paintMods() }

        keys = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8, 4, 8, 4) }
        fun key(label: String, tag: String? = null, action: () -> Unit) = keys.addView(TextView(this).apply {
            text = label
            this.tag = tag
            setTextColor(FOREGROUND)
            textSize = 15f
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(28, 18, 28, 18)
            setBackgroundColor(SURFACE)
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(4, 0, 4, 0) }
        })
        key("⌨") { input.toggleKeyboard() }
        key(tr("touch"), "touch") { input.directTouch = !input.directTouch; paintMods(); app.prefs.setDirectTouch(appId, input.directTouch) }
        key("esc") { input.tap(Evdev.KEY_ESC) }
        key("tab") { input.tap(Evdev.KEY_TAB) }
        key("ctrl", "ctrl") { input.stickyCtrl = !input.stickyCtrl; paintMods() }
        key("alt", "alt") { input.stickyAlt = !input.stickyAlt; paintMods() }
        key("←") { input.tap(Evdev.KEY_LEFT) }
        key("↓") { input.tap(Evdev.KEY_DOWN) }
        key("↑") { input.tap(Evdev.KEY_UP) }
        key("→") { input.tap(Evdev.KEY_RIGHT) }
        val bar = HorizontalScrollView(this).apply {
            setBackgroundColor(BACKGROUND)
            isHorizontalScrollBarEnabled = false
            addView(keys)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
            addView(FrameLayout(this@LinuxWindowActivity).apply {
                addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(input, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.TOP))
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        // Fenster endet über Navigationsleiste und Tastatur, nicht darunter
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        input.directTouch = app.prefs.directTouch(appId)
        paintMods()
        updateTitle()
    }

    private val appId get() = app.wayland.windows[id]?.appId.orEmpty()

    private fun paintMods() {
        keys.findViewWithTag<TextView>("touch")?.setBackgroundColor(if (input.directTouch) PINK else SURFACE)
        ctrlLabel?.setBackgroundColor(if (input.stickyCtrl) PINK else SURFACE)
        altLabel?.setBackgroundColor(if (input.stickyAlt) PINK else SURFACE)
    }

    fun updateTitle() {
        val info = app.wayland.windows[id] ?: return
        val label = info.title.ifEmpty { info.appId }
        setTaskDescription(
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                ActivityManager.TaskDescription.Builder().setLabel(label).setPrimaryColor(BACKGROUND).build()
            } else {
                @Suppress("DEPRECATION") ActivityManager.TaskDescription(label)
            },
        )
        title = info.title
    }

    override fun onResume() {
        super.onResume()
        input.requestFocus()
    }

    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener { app.wayland.pushClipboard() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        if (hasFocus) {
            Native.waylandFocus(id)
            app.sound.resume()
            app.wayland.pushClipboard()
            cm?.addPrimaryClipChangedListener(clipListener)
        } else {
            cm?.removePrimaryClipChangedListener(clipListener)
        }
    }

    override fun onDestroy() {
        if (id != 0) {
            app.wayland.unregister(id, this)
            // Aus den Recents weggewischt oder per Zurück beendet: das Linux-Fenster soll zugehen.
            if (isFinishing && id in app.wayland.windows) Native.waylandClose(id)
        }
        super.onDestroy()
    }

    // ---- Surface ----

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Native.waylandAttach(id, holder.surface, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Native.waylandDetach(id)
    }

    companion object {
        const val EXTRA_ID = "window"
        const val BTN_LEFT = 0x110
        const val BTN_RIGHT = 0x111
        const val BTN_MIDDLE = 0x112
        private val BACKGROUND get() = Palette.theme.background or Palette.OPAQUE
        private val SURFACE get() = Palette.theme.surface or Palette.OPAQUE
        private val FOREGROUND get() = Palette.theme.foreground or Palette.OPAQUE
        private val PINK get() = Palette.theme.second or Palette.OPAQUE
    }
}
