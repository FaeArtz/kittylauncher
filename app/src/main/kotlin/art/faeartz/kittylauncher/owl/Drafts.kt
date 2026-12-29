package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.linux.GuestFs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/** Ein Widget, das ein Agent vorgelegt hat (`purr widget`). Läuft erst, wenn der Mensch es hinzufügt. */
data class Draft(val name: String, val source: String) {
    val id get() = "file:$name"
}

/** Der Weg vom Agent ins Regal: Anleitung und Beispiele hinlegen, Vorgelegtes prüfen und bis zur Entscheidung aufheben. */
class Drafts(private val app: KittyApp) {
    private val dir = File(app.filesDir, "widget-draft")
    private val _waiting = MutableStateFlow(read())
    /** Das zuletzt vorgelegte; ein neues ersetzt es. */
    val waiting: StateFlow<Draft?> = _waiting

    private fun read(): Draft? = dir.listFiles().orEmpty().firstOrNull { it.extension == "owl" }?.let { Draft(it.name, it.readText()) }

    /** Prüft wie beim Hinzufügen; null = in Ordnung und vorgelegt, sonst was nicht stimmt (IO). */
    suspend fun offer(name: String, source: String): String? {
        check(source)?.let { return it }
        drop()
        dir.mkdirs()
        val d = Draft(safeName(name), source)
        File(dir, d.name).writeText(source)
        _waiting.value = d
        return null
    }

    fun drop() {
        dir.listFiles().orEmpty().forEach { it.delete() }
        _waiting.value = null
    }

    private suspend fun check(source: String): String? {
        val rights = app.widgets.rights(source)
        fun why(r: JSONObject) = if (r.has("line")) "line ${r.optInt("line")}: ${r.optString("error")}" else r.optString("error")
        if (rights.has("error")) return why(rights)
        val host = JSONObject().put("lang", "en").put("now", System.currentTimeMillis() / 1000.0).put("theme", OwlTheme.json())
        val r = Owl.call("load", 0, JSONObject().put("src", source).put("host", host))
        if (r.has("error")) return why(r)
        val id = r.getLong("id")
        try {
            val shown = Owl.call("render", id)
            if (shown.has("error")) return why(shown)
            shown.optJSONArray("errors")?.takeIf { it.length() > 0 }?.let { return it.optString(0) }
            for (c in canvases(shown.optJSONObject("tree"))) Owl.paint(id, c, 160f, 160f, 0.0, 0L).exceptionOrNull()?.let { return "canvas: ${it.message}" }
        } finally { Owl.call("close", id) }
        return null
    }

    private fun canvases(n: JSONObject?): List<Int> {
        if (n == null) return emptyList()
        val own = n.optJSONObject("p")?.optInt("\$canvas", -1)?.takeIf { it >= 0 }
        val inside = n.optJSONArray("c")?.let { a -> (0 until a.length()).flatMap { canvases(a.optJSONObject(it)) } }.orEmpty()
        return listOfNotNull(own) + inside
    }

    /** Legt Anleitung und Beispiele in Linux ab und gibt die erste Frage an den Agent zurück (IO). */
    fun prompt(wish: String): String {
        val home = app.proot.user?.let { "/home/$it" } ?: "/root"
        val folder = GuestFs.resolve(app.proot.rootfs, "$home/$FOLDER") ?: error("no home folder in linux")
        val examples = File(folder, "examples").apply { mkdirs() }
        fun put(asset: String, to: File) = app.assets.open(asset).use { i -> to.outputStream().use { i.copyTo(it) } }
        put("guest/WIDGETS.md", File(folder, "GUIDE.md"))
        for (e in EXAMPLES) put("widgets/$e.owl", File(examples, "$e.owl"))
        return words(wish)
    }

    companion object {
        const val FOLDER = "kitty-widgets"
        const val MAX = StoreCatalog.MAX_WIDGET
        val EXAMPLES = listOf("akku", "notes", "uhr", "system", "wetter", "calendar", "song", "2048", "claude-rings")

        fun words(wish: String) = "Build a home screen widget for kittylauncher. Read ~/$FOLDER/GUIDE.md first, it explains the language and how to hand the widget over " +
            "with `purr widget`. This is what I want: ${wish.trim()}"

        /** Nur ein Dateiname, aus dem auch später kein Pfad wird. */
        fun safeName(name: String): String {
            val base = name.substringAfterLast('/').removeSuffix(".owl").replace(Regex("[^A-Za-z0-9_-]"), "-").trim('-').take(60).ifEmpty { "widget" }
            return "$base.owl"
        }
    }
}
