package art.faeartz.kittylauncher.owl

import android.content.Context
import art.faeartz.kittylauncher.linux.Proot
import art.faeartz.kittylauncher.terminal.TerminalActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/**
 * Ein laufendes Widget: lädt es in die Engine, fragt Quellen ab, tickt Trigger und hält den Baum aktuell.
 * Läuft nur, solange [start] aktiv ist (die Seite sichtbar); [stop] hält alles an, die Werte bleiben.
 */
class WidgetHost(
    private val context: Context,
    private val proot: Proot,
    private val scope: CoroutineScope,
    val instance: String,
    /** Katalog-ID, an der die entzogenen Rechte hängen. */
    val widget: String,
    private val source: String,
    private val store: WidgetStore,
    private val permissions: Permissions,
    private val actions: ActionRunner,
) {
    private var id = 0L
    private val _tree = MutableStateFlow<JSONObject?>(null)
    val tree: StateFlow<JSONObject?> = _tree
    private val _renders = MutableStateFlow(0L)
    /** Zählt jeden neuen Baum; Canvases zeichnen dann neu, auch wenn ihr Knoten gleich aussieht. */
    val renders: StateFlow<Long> = _renders
    private val _error = MutableStateFlow<String?>(null)
    /** Lade- oder Laufzeitfehler, so wie die Kachel ihn zeigt. */
    val error: StateFlow<String?> = _error
    private var job: Job? = null
    private val sources = Sources(context, proot)
    private val lastRun = HashMap<String, Long>()
    private val lastArg = HashMap<String, String>()
    private val running = HashSet<String>()
    private val fileStamps = HashMap<String, Long>()
    private val started = System.nanoTime()
    private var tile = JSONObject()
    private var needsLinux = false
    private val sourceErrors = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Hinweis statt leerer Werte, solange Linux fehlt und das Widget Befehle braucht. */
    private val linuxHint: String? get() = when {
        !needsLinux -> null
        inTermux -> termux.problem()?.let { "termux: $it" }
        !proot.installed -> "needs Linux: set it up once in the terminal"
        else -> null
    }
    private val termux get() = (context.applicationContext as art.faeartz.kittylauncher.KittyApp).termux
    /** Befehle dieses Widgets laufen in Termux (Schalter im Rechte-Dialog). */
    val inTermux: Boolean get() = permissions.termux(widget)

    /** cmd/run im Arch oder in Termux, je nach Schalter. */
    private fun command(cmd: String, timeoutSec: Double): SourceOutput =
        if (inTermux) termux.run(cmd, timeoutSec) else sources.cmd(cmd, timeoutSec)
    /** Liest das Widget `time`? Dann zeichnen seine Canvases flüssig neu. */
    val animated: Boolean = Regex("""(?<![\w.])time(?![\w(])|\bevery\s+frame\b""").containsMatchIn(source)
    /** Hat es `every frame`? Dann läuft vor jedem Bild erst [frame]. */
    var framed = false; private set
    /** `fps:` des Widgets, sonst 30. */
    val fps: Int get() = (OwlValues.num(_tree.value?.optJSONObject("p")?.opt("fps")) ?: 30.0).toInt().coerceIn(1, 60)
    private var lastFrame = 0L
    private var hosts = emptySet<String>()
    val seconds: Double get() = (System.nanoTime() - started) / 1e9
    private val _web = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val web: kotlinx.coroutines.flow.Flow<String> = _web
    fun steerWeb(what: String) { _web.tryEmit(what) }

    /** Fehler aus dem Zeichnen (Bild, Shader); steht da, bis die Rechte oder das Widget sich ändern. */
    fun problem(text: String) { sourceErrors["draw"] = text }

    val images = OwlImages(scope) { src ->
        try {
            withContext(Dispatchers.IO) { image(src) }.also { sourceErrors.remove("image") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            sourceErrors["image"] = "image: ${e.message}"
            null
        }
    }

    private suspend fun image(src: String): androidx.compose.ui.graphics.ImageBitmap? = when {
        src.startsWith("app:") -> (context.applicationContext as art.faeartz.kittylauncher.KittyApp).apps.packageIcon(src.removePrefix("app:").substringBefore('@'))
        src.startsWith("art:") -> Media.art(src)
        src.startsWith("asset:") -> Owl.call("asset", id, JSONObject().put("name", src.removePrefix("asset:"))).optString("base64").takeIf { it.isNotEmpty() }?.let { OwlImages.decode(OwlImages.base64(it)) }
        src.startsWith("https://") -> {
            // Nur Server, die beim Hinzufügen dastanden: sonst trüge eine Bildadresse Daten sonstwohin
            val h = java.net.URL(src).host.lowercase()
            if (h !in hosts) error("$h is not written out in the widget")
            if (!allowed(RightKinds.NET)) error("permission revoked (network)")
            OwlImages.decode(OwlImages.fetch(context, src))
        }
        src.startsWith("/") || src.startsWith("~/") -> {
            if (!allowed(RightKinds.FILES)) error("permission revoked (files in arch)")
            sources.bytes(src)?.let(OwlImages::decode)
        }
        else -> null
    }

    /** Ein Schritt für `every frame { … }`; nach einer Pause höchstens 0,1 s, damit nichts springt. */
    suspend fun frame() {
        if (id == 0L) return
        val now = System.nanoTime()
        val dt = ((now - lastFrame) / 1e9).coerceIn(0.0, 0.1)
        lastFrame = now
        val r = Owl.call("frame", id, JSONObject().put("dt", dt).put("time", seconds))
        // speichern macht der normale Takt, nicht jedes Bild
        r.optJSONArray("actions")?.let { act(it) }
        render()
    }
    private var zones = JSONArray()

    suspend fun load(): Boolean {
        if (id != 0L) return true
        val r = Owl.call("load", 0, JSONObject().put("src", source).put("host", hostInfo()).put("restore", store.restore(instance)))
        if (r.has("error")) {
            _error.value = if (r.has("line")) "line ${r.optInt("line")}: ${r.optString("error")}" else r.optString("error")
            return false
        }
        id = r.getLong("id")
        needsLinux = Owl.call("sources", id).optJSONArray("sources")?.let { a ->
            (0 until a.length()).any { i -> a.getJSONObject(i).let { it.optString("kind") in setOf("cmd", "stream", "file") && !it.optBoolean("optional") } }
        } ?: false
        framed = r.optBoolean("frames")
        Owl.call("rights", 0, JSONObject().put("src", source)).optJSONArray("hosts")?.let { a -> hosts = (0 until a.length()).map { a.optString(it) }.toSet() }
        zones = r.optJSONArray("zones") ?: JSONArray()
        if (zones.length() > 0) Owl.call("host", id, JSONObject().put("zones", zoneOffsets()))
        render()
        return true
    }

    private fun hostInfo(): JSONObject {
        val now = System.currentTimeMillis() / 1000.0
        val offset = ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds
        return JSONObject()
            .put("theme", OwlTheme.json())
            .put("lang", art.faeartz.kittylauncher.UI_LOCALE.language)
            .put("now", now)
            .put("time", (System.nanoTime() - started) / 1e9)
            .put("utcOffset", offset)
            .put("tile", JSONObject(tile.toString()).put("linux", proot.installed).put("corners", 0.5).put("pixelIcons", false))
    }

    private fun zoneOffsets(): JSONObject {
        val out = JSONObject()
        for (i in 0 until zones.length()) {
            val z = zones.optString(i)
            runCatching { out.put(z, ZoneId.of(z).rules.getOffset(java.time.Instant.now()).totalSeconds) }
        }
        return out
    }

    /** Größe der Kachel in Zellen und dp, für `cols`, `rows`, `tileWidth`, `tileHeight`. */
    fun setTile(cols: Int, rows: Int, widthDp: Float, heightDp: Float) {
        tile = JSONObject().put("cols", cols).put("rows", rows).put("tileWidth", widthDp.toDouble()).put("tileHeight", heightDp.toDouble())
        scope.launch {
            if (id != 0L) {
                Owl.call("host", id, hostInfo())
                render()
            }
        }
    }

    private var shownBy: Any? = null

    /** [by] ist die Kachel, die ihn zeigt: beim Umzug auf eine andere Seite startet die neue oft, bevor die alte weg ist. */
    fun start(by: Any) { shownBy = by; start() }

    fun stop(by: Any) { if (shownBy === by) stop() }

    private fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            if (!load()) return@launch
            while (isActive) {
                val now = System.currentTimeMillis()
                Owl.call("host", id, hostInfo())
                handle(Owl.call("tick", id, JSONObject().put("now", now / 1000.0)))
                pollSources(now)
                render()
                delay(TICK_MS)
            }
        }
    }

    private fun stop() {
        job?.cancel()
        job = null
    }

    suspend fun close() {
        stop()
        if (id != 0L) Owl.call("close", id)
        id = 0
    }

    private suspend fun pollSources(now: Long) {
        val list = Owl.call("sources", id).optJSONArray("sources") ?: return
        for (i in 0 until list.length()) {
            val s = list.getJSONObject(i)
            val name = s.getString("name")
            val kind = s.getString("kind")
            val arg = if (s.isNull("arg")) null else s.get("arg").toString()
            // Musik ohne eigenes `every` jede Sekunde, sonst hinkt das Cover dem Song eine Minute nach
            val every = (s.optDouble("every", 60.0).let { if (kind == "android.media") minOf(it, 1.0) else it } * 1000).toLong()
            val changed = arg != lastArg[name] && (now - (lastRun[name] ?: 0)) >= 1000
            val due = now - (lastRun[name] ?: 0) >= every
            if (kind == "file" && arg != null) {
                // Dateien: neu lesen, wenn sie sich ändern
                val stamp = withContext(Dispatchers.IO) { sources.fileStamp(arg) }
                if (stamp == fileStamps[name] && !changed) continue
                fileStamps[name] = stamp
            } else if (!(due || changed)) {
                continue
            }
            if (name in running) continue
            lastRun[name] = now
            lastArg[name] = arg ?: ""
            // Recht entzogen: die Quelle bekommt einen Fehler statt eines Werts, die Kachel zeigt warum
            val cat = RightKinds.ofSource(kind)
            if (!permissions.allowed(widget, cat)) {
                sourceErrors[name] = "$name: permission revoked (${RightKinds.label(cat!!)})"
                if (kind.startsWith("android.")) {
                    handle(Owl.call("setValue", id, JSONObject().put("name", name).put("value", JSONObject.NULL)))
                } else {
                    handle(Owl.call("setSource", id, JSONObject().put("name", name).put("out", "").put("err", "permission revoked").put("code", 126)))
                }
                continue
            }
            when (kind) {
                "clock" -> handle(Owl.call("setValue", id, JSONObject().put("name", name).put("value", now / 1000.0)))
                "cmd" -> if (arg != null) run(name, s.optBoolean("status")) { command(arg, s.optDouble("timeout", 10.0)) }
                "http" -> if (arg != null) run(name, s.optBoolean("status")) { sources.http(arg, s.optJSONObject("headers"), s.optDouble("timeout", 10.0)) }
                "file" -> if (arg != null) run(name, true) { sources.file(arg).first }
                else -> if (kind.startsWith("android.")) {
                    val v = withContext(Dispatchers.IO) { sources.android(kind.removePrefix("android.")) }
                    handle(Owl.call("setValue", id, JSONObject().put("name", name).put("value", v ?: JSONObject.NULL)))
                }
            }
        }
    }

    /** Langsame Quellen laufen nebenher, damit eine hängende nicht die anderen aufhält. */
    private fun run(name: String, handlesErrors: Boolean, block: () -> SourceOutput) {
        running += name
        scope.launch {
            val r = try { withContext(Dispatchers.IO) { block() } } finally { running -= name }
            if (id == 0L) return@launch
            // Fehler zeigen, die das Widget nicht selbst auswertet (wie upstreams .errors/, nur sichtbar)
            val failed = !handlesErrors && r.code != 0 && r.err.isNotBlank()
            if (failed) sourceErrors[name] = "$name: ${r.err.lineSequence().first { it.isNotBlank() }.take(120)}" else sourceErrors.remove(name)
            handle(Owl.call("setSource", id, JSONObject().put("name", name).put("out", r.out).put("err", r.err).put("code", r.code)))
            render()
        }
    }

    suspend fun render() {
        if (id == 0L) return
        val r = Owl.call("render", id)
        if (r.has("error")) {
            _error.value = r.optString("error")
        } else {
            _error.value = r.optJSONArray("errors")?.takeIf { it.length() > 0 }?.optString(0) ?: linuxHint ?: sourceErrors.values.firstOrNull()
            _tree.value = r.getJSONObject("tree")
            _renders.value++
        }
    }

    suspend fun draw(canvas: Int, w: Float, h: Float): JSONArray? {
        if (id == 0L) return null
        if (animated) Owl.call("host", id, JSONObject().put("time", (System.nanoTime() - started) / 1e9))
        val r = Owl.call("draw", id, JSONObject().put("canvas", canvas).put("w", w.toDouble()).put("h", h.toDouble()))
        if (r.has("error")) {
            _error.value = r.optString("error")
            return null
        }
        return r.optJSONArray("ops")
    }

    fun fire(handler: Int, args: JSONObject = JSONObject()) {
        scope.launch {
            if (id == 0L) return@launch
            handle(Owl.call("fire", id, JSONObject().put("handler", handler).put("args", args)))
            render()
        }
    }

    private suspend fun handle(r: JSONObject) {
        if (r.has("error")) {
            _error.value = r.optString("error")
            return
        }
        r.optJSONArray("actions")?.let { act(it) }
        val p = Owl.call("persisted", id)
        store.save(instance, p.optJSONObject("plain"), p.optJSONObject("secret"))
    }

    private suspend fun act(list: JSONArray) {
        for (i in 0 until list.length()) {
            val a = list.getJSONObject(i)
            val into = if (a.isNull("into")) null else a.optString("into")
            val result = actions.run(this@WidgetHost, a.getString("name"), a.getJSONArray("args"))
            if (result != null && into != null) {
                handle(Owl.call("setState", id, JSONObject().put("name", into).put("value", result)))
            }
            if (a.getString("name") in setOf("refresh", "media", "calendar")) lastRun.clear()
        }
    }

    /** Darf das Widget das noch? Für Aktionen ([ActionRunner]). */
    fun allowed(cat: String?): Boolean = permissions.allowed(widget, cat)

    /** Rechte geändert: alle Quellen gleich neu abfragen, damit Fehler kommen oder gehen. */
    fun rightsChanged() {
        lastRun.clear()
        sourceErrors.clear()
        images.forget()
        // sonst liest file() erst nach der nächsten Dateiänderung wieder
        fileStamps.clear()
    }

    /** Für `x = run("…")`: Befehl im Arch, Ausgabe getrimmt als neuer Wert. */
    fun runForValue(cmd: String): String = command(cmd, 30.0).out.trimEnd()

    /** terminal("…") aus einem Widget: Arch-Terminal oder Termux-Sitzung. */
    fun openTerminal(from: Context, cmd: String, title: String?) {
        if (inTermux) termux.openSession(from, cmd.ifBlank { null }, title ?: "widget")
        else from.startActivity(TerminalActivity.intent(from, cmd, title).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        const val TICK_MS = 250L
    }
}
