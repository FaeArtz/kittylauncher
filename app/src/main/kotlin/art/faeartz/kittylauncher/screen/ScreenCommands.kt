package art.faeartz.kittylauncher.screen

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.purr.Json
import art.faeartz.kittylauncher.purr.Reply
import art.faeartz.kittylauncher.screen.ScreenService.Companion.box
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** `purr screen …`: lesen, tippen, schreiben, wischen in freigegebenen Apps. Immer ein Befehl nach dem anderen. */
class ScreenCommands(private val app: KittyApp) {
    private val prefs get() = app.screenPrefs
    private val one = Mutex()
    /** Elemente der letzten Ausgabe: nur deren Nummern gelten. */
    private var elements: List<Element> = emptyList()

    suspend fun run(args: List<String>, outDir: File): Reply = one.withLock {
        val sub = args.firstOrNull() ?: "read"
        val rest = args.drop(1)
        if (sub == "apps") return apps()
        val s = ScreenService.instance ?: return Reply.Denied("screen control is not switched on in android: kittylauncher → settings → purr → screen")
        if (s.locked) return Reply.NotNow("the phone is locked")
        s.showBar()
        when (sub) {
            "read" -> read(s)
            "open" -> open(s, rest)
            "tap" -> tap(s, rest, 60)
            "hold" -> tap(s, rest, 800)
            "type" -> type(s, rest)
            "swipe" -> swipe(s, rest)
            "key" -> key(s, rest)
            "shot" -> shot(s, outDir)
            "done" -> done()
            else -> Reply.Usage("unknown: screen $sub. see purr help")
        }
    }

    private fun label(pkg: String) = runCatching { app.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

    private fun apps(): Reply {
        val rules = prefs.rules
        val all = app.apps.lastItems.ifEmpty { app.apps.items() }.filterIsInstance<art.faeartz.kittylauncher.apps.LaunchItem.AndroidApp>().filter { it.user == 0L }
            .distinctBy { it.packageName }.filter { rules.allowed(it.packageName) }
        return Reply.Ok(Json.enc(all.map { mapOf("name" to it.label, "package" to it.packageName) }),
            note = if (all.isEmpty()) "no app is allowed yet: kittylauncher → settings → purr → screen" else "")
    }

    /** Was zu sehen ist. Steht etwas nicht Freigegebenes vorne, nur dessen Name. */
    private fun read(s: ScreenService): Reply {
        val root = s.front() ?: return Reply.NotNow("nothing to read right now, try again")
        val pkg = root.packageName?.toString()
        if (!prefs.rules.allowed(pkg)) {
            elements = emptyList()
            return Reply.Ok(Json.enc(mapOf("app" to pkg?.let(::label), "package" to pkg, "allowed" to false, "elements" to emptyList<Any>())), note = "this app is not allowed")
        }
        elements = Outline.of(Node(root))
        return Reply.Ok(Json.enc(mapOf("app" to label(pkg!!), "package" to pkg, "allowed" to true, "elements" to elements.map { it.map() })),
            note = if (elements.size >= Outline.MAX) "only the first ${Outline.MAX} elements" else "")
    }

    /** Nach einer Aktion warten, bis die App zur Ruhe kommt, dann gleich zeigen, was daraus wurde. */
    private suspend fun settled(s: ScreenService): Reply {
        val start = SystemClock.uptimeMillis()
        delay(250)
        while (SystemClock.uptimeMillis() - start < 2500 && SystemClock.uptimeMillis() - s.lastChange < 300) delay(50)
        // Stopp gedrückt, während gewartet wurde
        if (ScreenService.instance == null) return STOPPED
        return read(s)
    }

    private suspend fun open(s: ScreenService, args: List<String>): Reply {
        val want = args.joinToString(" ").trim().ifEmpty { return Reply.Usage("usage: purr screen open <app or package>") }
        val all = app.apps.lastItems.ifEmpty { app.apps.items() }.filterIsInstance<art.faeartz.kittylauncher.apps.LaunchItem.AndroidApp>().filter { it.user == 0L }
        val item = all.firstOrNull { it.packageName == want } ?: all.firstOrNull { it.label.equals(want, true) } ?: return Reply.None("no app called '$want'")
        if (!prefs.rules.allowed(item.packageName)) return notAllowed(item.label)
        val intent = app.packageManager.getLaunchIntentForPackage(item.packageName) ?: return Reply.None("${item.label} can't be opened")
        s.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val end = SystemClock.uptimeMillis() + 6000
        while (SystemClock.uptimeMillis() < end && s.front()?.packageName != item.packageName) delay(100)
        return settled(s)
    }

    private suspend fun tap(s: ScreenService, args: List<String>, ms: Long): Reply {
        val xy = args.mapNotNull { it.toIntOrNull() }
        if (args.size == 2 && xy.size == 2) return touch(s, xy[0], xy[1], ms)
        val e = find(args) ?: return Reply.None("no such element. ids are only valid until the next command, read again")
        val n = (e.node as Node).info
        fresh(n)?.let { return it }
        // Lieber dem Element selbst sagen als auf eine Stelle tippen: dort kann inzwischen etwas anderes liegen
        val action = if (ms > 500) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        if ((if (ms > 500) n.isLongClickable else n.isClickable) && n.performAction(action)) return settled(s)
        val r = Rect().also(n::getBoundsInScreen)
        return touch(s, r.centerX(), r.centerY(), ms)
    }

    private suspend fun touch(s: ScreenService, x: Int, y: Int, ms: Long): Reply {
        if (!prefs.rules.mayTouch(s.windowList(), x, y)) return notAllowed("what is at $x $y")
        if (!s.gesture(listOf(x to y), ms)) return Reply.Error("android did not carry out the tap")
        return settled(s)
    }

    private suspend fun type(s: ScreenService, args: List<String>): Reply {
        if (args.isEmpty()) return Reply.Usage("usage: purr screen type <text> [id]")
        val byId = args.size > 1
        val n = if (byId) (find(listOf(args[1])) ?: return Reply.None("no such element, read again")).let { (it.node as Node).info }
        else s.front()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return Reply.None("no text field is selected. give its id: purr screen type <text> <id>")
        fresh(n)?.let { return it }
        if (n.isPassword) return Reply.Denied("password fields are off limits, the user has to fill them in")
        if (!n.isEditable) return Reply.None("that is not a text field")
        if (!s.setText(n, args[0])) return Reply.Error("the field did not take the text")
        return settled(s)
    }

    private suspend fun swipe(s: ScreenService, args: List<String>): Reply {
        val n = args.mapNotNull { it.toIntOrNull() }
        val root = s.front() ?: return Reply.NotNow("nothing to swipe right now")
        val b = Rect().also(root::getBoundsInScreen).box()
        val (from, to) = if (n.size == 4 && args.size == 4) (n[0] to n[1]) to (n[2] to n[3]) else {
            fun at(fx: Double, fy: Double) = (b.left + (b.right - b.left) * fx).toInt() to (b.top + (b.bottom - b.top) * fy).toInt()
            when (args.singleOrNull()) {
                "up" -> at(.5, .7) to at(.5, .3); "down" -> at(.5, .3) to at(.5, .7)
                "left" -> at(.8, .5) to at(.2, .5); "right" -> at(.2, .5) to at(.8, .5)
                else -> return Reply.Usage("usage: purr screen swipe up|down|left|right, or x1 y1 x2 y2")
            }
        }
        // Eine Geste gehört dem Fenster, in dem sie anfängt; das Ende auch prüfen (Ziehen in ein anderes Fenster)
        val w = s.windowList()
        if (!prefs.rules.mayTouch(w, from.first, from.second) || !prefs.rules.mayTouch(w, to.first, to.second)) return notAllowed("this part of the screen")
        if (!s.gesture(listOf(from, to), 300)) return Reply.Error("android did not carry out the swipe")
        return settled(s)
    }

    private suspend fun key(s: ScreenService, args: List<String>): Reply {
        val front = s.front()
        val allowed = prefs.rules.allowed(front?.packageName?.toString())
        val ok = when (args.singleOrNull()) {
            "home" -> s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "back" -> if (allowed) s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) else return notAllowed("the app in front")
            "enter" -> {
                if (Build.VERSION.SDK_INT < 30) return Reply.Error("enter needs android 11, tap the button instead")
                if (!allowed) return notAllowed("the app in front")
                front?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) ?: return Reply.None("no text field is selected")
            }
            else -> return Reply.Usage("usage: purr screen key back|home|enter")
        }
        return if (ok) settled(s) else Reply.Error("android did not carry out the key")
    }

    private suspend fun shot(s: ScreenService, outDir: File): Reply {
        if (!prefs.rules.allowed(s.front()?.packageName?.toString())) return notAllowed("the app in front")
        val b = s.shot(prefs.rules).getOrElse { return Reply.Error(it.message ?: "no screenshot") }
        outDir.mkdirs()
        File(outDir, "screen.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Reply.Ok()
    }

    /** Fertig: zurück in das Terminal, aus dem der Agent kam. */
    private fun done(): Reply {
        elements = emptyList()
        val tasks = app.getSystemService(ActivityManager::class.java).appTasks
        val t = tasks.firstOrNull { it.taskInfo.baseActivity?.className?.endsWith("TerminalActivity") == true }
        runCatching { t?.moveToFront() }
        return if (t != null) Reply.Ok() else Reply.None("no terminal is open")
    }

    private fun find(args: List<String>): Element? {
        val q = args.joinToString(" ").trim()
        q.toIntOrNull()?.let { id -> return elements.firstOrNull { it.id == id } }
        val hits = elements.filter { it.node.clickable || it.node.editable }.ifEmpty { elements }
        return hits.firstOrNull { it.text.equals(q, true) } ?: hits.filter { it.text.contains(q, true) }.singleOrNull()
    }

    /** Gibt es das Element noch, und darf man seine App (noch) anfassen? */
    private fun fresh(n: AccessibilityNodeInfo): Reply? = when {
        !n.refresh() || !n.isVisibleToUser -> Reply.None("the element is gone, read again")
        !prefs.rules.allowed(n.packageName?.toString()) -> notAllowed("this app")
        else -> null
    }

    private fun notAllowed(what: String) = Reply.Denied("$what is not allowed. the user can pick apps in kittylauncher → settings → purr → screen")

    /** Android-Knoten hinter der testbaren Schnittstelle. */
    private class Node(val info: AccessibilityNodeInfo) : UiNode {
        override val text get() = info.text?.toString()
        override val label get() = info.contentDescription?.toString()
        override val hint get() = info.hintText?.toString()
        override val role get() = info.className?.toString()?.substringAfterLast('.')?.takeIf { it !in PLAIN }?.lowercase().orEmpty()
        override val box = Rect().also(info::getBoundsInScreen).box()
        override val visible get() = info.isVisibleToUser
        override val clickable get() = info.isClickable
        override val editable get() = info.isEditable
        override val scrollable get() = info.isScrollable
        override val password get() = info.isPassword
        @Suppress("DEPRECATION") override val checked get() = if (info.isCheckable) info.isChecked else null
        override val selected get() = info.isSelected
        override val enabled get() = info.isEnabled
        override val children by lazy { (0 until info.childCount).mapNotNull { i -> info.getChild(i)?.let(::Node) } }
    }

    companion object {
        private val STOPPED = Reply.Denied("the user pressed stop. ask before you go on")
        private val PLAIN = setOf("View", "ViewGroup", "FrameLayout", "LinearLayout", "RelativeLayout", "ConstraintLayout", "ComposeView")
    }
}
