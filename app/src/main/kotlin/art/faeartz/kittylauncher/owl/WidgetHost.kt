package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import art.faeartz.kittylauncher.linux.Proot
import art.faeartz.kittylauncher.terminal.TerminalActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** Eine Zeichnung aus der Engine. [ops] fehlt, wenn sie noch dieselbe ist; [moving]: das nächste Bild kann anders aussehen. */
class Drawn(val drawing: Drawing?, val mark: Long, val moving: Boolean)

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
    /** Vorschau: kein Recht, keine Aktion. */
    private val quiet: Boolean = false,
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
    /** Kennzeichen des letzten Baums und der zuletzt gespeicherten Werte: Gleiches schickt die Engine nicht noch einmal. */
    private var treeMark = ""
    private var savedMark = ""
    private val rendering = kotlinx.coroutines.sync.Mutex()
    /** Die Farben ändern sich fast nie, also nur bei einem Themenwechsel mitschicken. */
    private var sentColors: Map<String, Long>? = null
    private val sourceErrors = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Hinweis statt leerer Werte, solange Linux fehlt und das Widget Befehle braucht. */
    private val linuxHint: String? get() = when {
        !needsLinux -> null
        inTermux -> termux.problem()?.let { "termux: $it" }
        !proot.installed -> tr("needs Linux: set it up once in the terminal")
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
    val fps: Int get() = (OwlValues.num(_tree.value?.optJSONObject("p")?.opt("fps")) ?: 30.0).toInt().coerceIn(1, if (power.isPowerSaveMode) SAVER_FPS else 60)
    private val power = context.getSystemService(android.os.PowerManager::class.java)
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
            if (h !in hosts) error(tr("{} is not written out in the widget", h))
            if (!allowed(RightKinds.NET)) error(tr("permission revoked (network)"))
            OwlImages.decode(OwlImages.fetch(context, src))
        }
        src.startsWith("/") || src.startsWith("~/") -> {
            if (!allowed(RightKinds.FILES)) error(tr("permission revoked (files in arch)"))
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
        sentColors = null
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
        val colors = OwlTheme.colors
        return JSONObject()
            .apply { if (colors !== sentColors) { put("theme", OwlTheme.json()); sentColors = colors } }
            .put("lang", art.faeartz.kittylauncher.ui.UI_LOCALE.language)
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
                val t = Owl.call("tick", id, JSONObject().put("now", now / 1000.0))
                handle(t)
                val fastest = pollSources(now)
                render()
                val pause = pause(System.currentTimeMillis(), animated || t.optBoolean("quick"), fastest)
                withTimeoutOrNull(pause) { wake.receive() }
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

    /** Weckt [start] vor der Zeit: nach einem Tippen kann eine Quelle etwas anderes wollen. */
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** Fragt ab, was fällig ist; gibt den kürzesten Abstand aller Quellen in Millisekunden zurück. */
    private suspend fun pollSources(now: Long): Long {
        var fastest = Long.MAX_VALUE
        val list = Owl.call("sources", id).optJSONArray("sources") ?: return fastest
        for (i in 0 until list.length()) {
            val s = list.getJSONObject(i)
            val name = s.getString("name")
            val kind = s.getString("kind")
            val arg = if (s.isNull("arg")) null else s.get("arg").toString()
            // Musik ohne eigenes `every` jede Sekunde, sonst hinkt das Cover dem Song eine Minute nach
            val every = (s.optDouble("every", 60.0).let { if (kind == "android.media") minOf(it, 1.0) else it } * 1000).toLong()
            fastest = minOf(fastest, every)
            val changed = arg != lastArg[name] && (now - (lastRun[name] ?: 0)) >= 1000
            val due = now - (lastRun[name] ?: 0) >= every
            // Vor dem Stempel prüfen, sonst gilt eine Änderung während des Lesens als gelesen
            if (name in running) continue
            if (kind == "file" && arg != null) {
                // Dateien: neu lesen, wenn sie sich ändern
                val stamp = withContext(Dispatchers.IO) { sources.fileStamp(arg) }
                if (stamp == fileStamps[name] && !changed) continue
                fileStamps[name] = stamp
            } else if (!(due || changed)) {
                continue
            }
            lastRun[name] = counted(now, every)
            lastArg[name] = arg ?: ""
            // Recht entzogen: die Quelle bekommt einen Fehler statt eines Werts, die Kachel zeigt warum
            val cat = RightKinds.ofSource(kind)
            if (!allowed(cat)) {
                sourceErrors[name] = tr("{}: permission revoked ({})", name, RightKinds.label(cat!!))
                if (kind.startsWith("android.")) {
                    handle(Owl.call("setValue", id, JSONObject().put("name", name).put("value", JSONObject.NULL)))
                } else {
                    handle(Owl.call("setSource", id, JSONObject().put("name", name).put("out", "").put("err", tr("permission revoked")).put("code", 126)))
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
        return fastest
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
            wake.trySend(Unit)
        }
    }

    suspend fun render() {
        if (id == 0L) return
        // Der Reihe nach, sonst überholt ein alter Baum einen neuen
        rendering.withLock { renderNow() }
    }

    private suspend fun renderNow() {
        val r = Owl.call("render", id, JSONObject().put("seen", treeMark))
        if (r.has("error")) {
            _error.value = r.optString("error")
        } else {
            _error.value = r.optJSONArray("errors")?.takeIf { it.length() > 0 }?.optString(0) ?: linuxHint ?: sourceErrors.values.firstOrNull()
            r.optJSONObject("tree")?.let { _tree.value = it; treeMark = r.optString("mark") }
            // Auch bei gleichem Baum: eine Zeichnung kann Werte lesen, die darin nicht vorkommen
            _renders.value++
        }
    }

    /** [seen] ist das Kennzeichen der Zeichnung, die schon zu sehen ist; ist sie noch dieselbe, fehlt sie. */
    suspend fun draw(canvas: Int, w: Float, h: Float, seen: Long): Drawn? {
        if (id == 0L) return null
        return Owl.paint(id, canvas, w, h, seconds, seen).getOrElse { _error.value = it.message; null }
    }

    fun fire(handler: Int, args: JSONObject = JSONObject()) {
        scope.launch {
            if (id == 0L) return@launch
            handle(Owl.call("fire", id, JSONObject().put("handler", handler).put("args", args).put("time", seconds)))
            render()
            wake.trySend(Unit)
        }
    }

    val switches: List<Switch> = Switch.of(source)

    fun isOn(s: Switch): Boolean = store.restore(instance).optBoolean(s.name, s.default)

    /** Schalter aus dem Kachel-Menü ([Switch]). */
    fun set(s: Switch, on: Boolean) {
        scope.launch {
            if (id == 0L) return@launch
            handle(Owl.call("setState", id, JSONObject().put("name", s.name).put("value", on)))
            render()
        }
    }

    private suspend fun handle(r: JSONObject) {
        if (r.has("error")) {
            _error.value = r.optString("error")
            return
        }
        r.optJSONArray("actions")?.let { act(it) }
        val r2 = Owl.call("persisted", id, JSONObject().put("seen", savedMark))
        val p = r2.optJSONObject("values") ?: return
        store.save(instance, p.optJSONObject("plain"), p.optJSONObject("secret"))
        savedMark = r2.optString("mark")
    }

    private suspend fun act(list: JSONArray) {
        if (quiet) return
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
    fun allowed(cat: String?): Boolean = if (quiet) cat == null else permissions.allowed(widget, cat)

    /** Rechte geändert: alle Quellen gleich neu abfragen, damit Fehler kommen oder gehen. */
    fun rightsChanged() {
        lastRun.clear()
        sourceErrors.clear()
        images.forget()
        // sonst liest file() erst nach der nächsten Dateiänderung wieder
        fileStamps.clear()
        wake.trySend(Unit)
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
        /** Ab wann der Abstand zur nächsten Abfrage zählt: ab der vollen Sekunde, sonst überspringen Uhren ab und zu eine. */
        fun counted(now: Long, every: Long): Long = if (every >= 1000) now - now % 1000 else now

        /** Bis zum nächsten Nachsehen: ruhigen Widgets reicht jede volle Sekunde (Uhren springen dann auch genau). */
        fun pause(now: Long, quick: Boolean, fastest: Long): Long = if (quick || fastest < 1000) TICK_MS else 1000 - now % 1000
        /** Mehr Bilder pro Sekunde gibt es im Energiesparmodus nicht. */
        const val SAVER_FPS = 10
    }
}
