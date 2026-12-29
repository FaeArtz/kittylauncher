package art.faeartz.kittylauncher.backup

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.cats.CatsState
import art.faeartz.kittylauncher.owl.GRID_COLS
import art.faeartz.kittylauncher.owl.Placement
import art.faeartz.kittylauncher.owl.RightKinds
import art.faeartz.kittylauncher.owl.StoreCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Inhalt einer Sicherung: Einstellungen je SharedPreferences-Datei und Dateien aus files/. Die Datei kann von überall
 * kommen, und ein falscher Typ ließe den Launcher bei jedem Start abstürzen. Darum kommt nur durch, was [Fields] kennt.
 */
class Backup(val created: Long, val app: String, val prefs: Map<String, Map<String, Any>>, val files: Map<String, ByteArray>) {
    val placements: List<Placement> get() = (prefs["owl"]?.get("placements") as? String)?.let(Fields::placements).orEmpty()
    val cats: Int get() = files[CATS]?.let { CatsState.from(JSONObject(it.decodeToString())).cats.size } ?: 0

    /** Mitgebrachte Widgets: Katalog-Name → Quelltext. */
    val widgets: Map<String, String> get() = files.filterKeys { it.endsWith(".owl") }.entries.associate { (path, data) -> widgetId(path) to data.decodeToString() }

    /** Dieselbe Sicherung, aber [revoked] sagt für jedes mitgebrachte Widget, was es nicht darf. */
    fun withRevoked(revoked: Map<String, Set<String>>): Backup {
        val owl = prefs["owl"].orEmpty() + revoked.map { (id, cats) -> "revoked:$id" to cats }
        return Backup(created, app, prefs + ("owl" to owl), files)
    }

    fun write(out: OutputStream) = ZipOutputStream(out).use { zip ->
        val all = JSONObject()
        for ((file, values) in prefs) all.put(file, JSONObject().apply { values.forEach { (k, v) -> put(k, if (v is Set<*>) JSONArray(v.toList()) else v) } })
        fun entry(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
        entry(HEAD, JSONObject().put("format", FORMAT).put("app", app).put("created", created).put("settings", all)
            .put("files", JSONArray(files.keys.toList())).toString(1).toByteArray())
        files.forEach { (path, data) -> entry(path, data) }
    }

    companion object {
        const val FORMAT = 1
        const val HEAD = "backup.json"
        const val CATS = "cats.json"
        const val PICTURE = "background.jpg"
        const val MOTION = "background.anim"
        private const val MAX_FILES = 500
        private const val MAX_TOTAL = 64 shl 20
        private val OWN = Regex("^widgets/[A-Za-z0-9_-][A-Za-z0-9._-]{0,120}\\.owl$")
        private val STORE = Regex("^widgets/store/[a-z0-9][a-z0-9-]{0,39}\\.(owl|json)$")

        private val ICONS = Regex("^icons/(own_)?[a-z0-9][a-z0-9-]{0,39}\\.txt$")

        /** So viele Bytes darf die Datei haben; 0 = gehört nicht in eine Sicherung. */
        fun limit(path: String): Int = when {
            path == HEAD || path == CATS -> 8 shl 20
            path == PICTURE || path == MOTION -> 32 shl 20
            OWN.matches(path) || STORE.matches(path) -> StoreCatalog.MAX_WIDGET
            ICONS.matches(path) -> art.faeartz.kittylauncher.icons.PixelPack.MAX_BYTES
            else -> 0
        }

        fun widgetId(path: String) = if (path.startsWith("widgets/store/")) "store:" + path.removePrefix("widgets/store/").removeSuffix(".owl")
        else "file:" + path.removePrefix("widgets/")

        /** Liest und prüft; wirft mit einem Satz für den Menschen. [own]: vom Launcher selbst abgelegt, mit Geheimnissen. */
        fun read(input: InputStream, own: Boolean = false): Backup {
            val files = LinkedHashMap<String, ByteArray>()
            var total = 0
            try {
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        val max = limit(e.name)
                        // Fremdes überspringen: eine neuere Version darf mehr hineinlegen
                        if (e.isDirectory || max == 0) continue
                        val data = zip.readUpTo(minOf(max, MAX_TOTAL - total)) ?: error(tr("this backup is too big"))
                        total += data.size
                        check(files.size < MAX_FILES) { tr("this backup has too many files") }
                        files[e.name] = data
                    }
                }
            } catch (e: java.io.IOException) {
                error(tr("this file is damaged"))
            }
            val head = files.remove(HEAD) ?: error(tr("this is not a kittylauncher backup"))
            val j = runCatching { JSONObject(head.decodeToString()) }.getOrNull() ?: error(tr("this backup is damaged"))
            val format = j.optInt("format")
            check(format >= 1) { tr("this is not a kittylauncher backup") }
            check(format <= FORMAT) { tr("this backup is from a newer kittylauncher, update first") }
            // Abgebrochen kopiert: endet die Datei zwischen zwei Einträgen, fiele es sonst nicht auf
            val listed = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until listed.length()) listed.optString(i).let { check(limit(it) == 0 || it in files) { tr("this file is damaged") } }
            files[CATS]?.let { c -> check(runCatching { CatsState.from(JSONObject(c.decodeToString())) }.isSuccess) { tr("the cats in this backup are damaged") } }
            val settings = j.optJSONObject("settings") ?: JSONObject()
            val prefs = Fields.FILES.associateWith { f ->
                val o = settings.optJSONObject(f) ?: JSONObject()
                Fields.clean(f, o.keys().asSequence().associateWith { o.get(it) }, own)
            }
            return Backup(j.optLong("created"), j.optString("app").take(40), prefs, files)
        }

        private fun InputStream.readUpTo(max: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = read(buf)
                if (n < 0) return out.toByteArray()
                out.write(buf, 0, n)
                if (out.size() > max) return null
            }
        }
    }
}

/**
 * Welche Einstellungen in eine Sicherung gehören und welchen Typ sie haben. Nicht dabei: Passwörter (Widget-Geheimnisse,
 * Nextcloud), alles, was Agents oder Linux am Handy erlaubt (purr, screen, Ordner, Termux), die Store-Adresse und was an
 * diesem Handy hängt (Grafikchip, geladene Sprachmodelle).
 */
object Fields {
    private enum class Type { BOOL, TEXT, NUMBER, SET }

    private val KNOWN: Map<String, Map<String, Type>> = mapOf(
        "kitty" to mapOf(
            "icons" to Type.BOOL, "agent" to Type.TEXT, "favorites" to Type.TEXT, "layout" to Type.TEXT, "theme" to Type.TEXT,
            "look" to Type.TEXT, "lang" to Type.TEXT, "backdrop" to Type.TEXT, "monoIcons" to Type.BOOL, "iconPack" to Type.TEXT, "pet" to Type.TEXT, "shortcuts" to Type.BOOL,
            "voiceLanguage" to Type.TEXT, "voiceSend" to Type.BOOL, "directTouch" to Type.SET, "termFont" to Type.NUMBER,
            "ownTheme" to Type.TEXT, "deepBlack" to Type.BOOL, "corners" to Type.TEXT, "tileOpacity" to Type.TEXT, "clock12" to Type.BOOL,
            "clockSeconds" to Type.BOOL, "columns" to Type.TEXT, "favoriteNames" to Type.BOOL, "swipeDown" to Type.BOOL, "hidden" to Type.SET,
            "collapsed" to Type.SET, "groups" to Type.SET, "sound" to Type.BOOL, "assistListens" to Type.BOOL,
            "linuxLook" to Type.TEXT, "stayAwake" to Type.BOOL, "dots" to Type.BOOL,
            "gestureDown" to Type.TEXT, "gestureTap" to Type.TEXT, "tileGap" to Type.TEXT, "tileBorder" to Type.TEXT, "tileGlass" to Type.BOOL, "privateKeyboard" to Type.BOOL,
        ),
        "owl" to mapOf("placements" to Type.TEXT),
        "updates" to mapOf("auto" to Type.BOOL),
    )
    val FILES get() = KNOWN.keys

    private fun type(file: String, key: String, own: Boolean): Type? = KNOWN[file]?.get(key) ?: if (file != "owl") null else when {
        key.startsWith("values:") -> Type.TEXT
        key.startsWith("revoked:") -> Type.SET
        own && key.startsWith("secret:") -> Type.TEXT
        else -> null
    }

    /** Ob eine Wiederherstellung diesen Schlüssel ersetzt; alles andere bleibt, wie es ist. */
    fun known(file: String, key: String, own: Boolean) = type(file, key, own) != null

    fun clean(file: String, values: Map<String, *>, own: Boolean = false): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for ((k, v) in values) {
            val good: Any? = when (type(file, k, own)) {
                Type.BOOL -> v as? Boolean
                Type.TEXT -> v as? String
                Type.NUMBER -> (v as? Number)?.toFloat()?.takeIf { it in 4f..40f }
                Type.SET -> when (v) {
                    is Set<*> -> v.filterIsInstance<String>().toSet()
                    is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it) as? String }.toSet()
                    else -> null
                }
                null -> null
            }
            if (good != null) out[k] = good
        }
        if (file == "owl") {
            val tiles = placements(out["placements"] as? String)
            val ids = tiles.map { it.instance }.toSet()
            out["placements"] = JSONArray(tiles.map { it.json() }).toString()
            out.keys.removeAll { k -> (k.startsWith("values:") || k.startsWith("secret:")) && k.substringAfter(':') !in ids }
            out.entries.removeAll { (k, v) -> k.startsWith("values:") && runCatching { JSONObject(v as String) }.isFailure }
        }
        return out
    }

    /** Nur Kacheln, die ins Raster passen, jede einmal und ohne Überlappung. */
    fun placements(text: String?): List<Placement> {
        val a = runCatching { JSONArray(text ?: "[]") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Placement>()
        for (i in 0 until a.length()) {
            val p = runCatching { Placement.from(a.getJSONObject(i)) }.getOrNull() ?: continue
            if (p.instance.isBlank() || p.page !in 0..99 || p.row !in 0..99 || p.h !in 1..99 || p.w !in 1..GRID_COLS || p.col !in 0..GRID_COLS - p.w) continue
            if (out.none { it.instance == p.instance || it.overlaps(p) }) out += p
        }
        return out
    }

    /**
     * Was mitgebrachte Widgets nach dem Wiederherstellen nicht dürfen. Liegt genau dieses Widget schon auf dem Handy,
     * hat der Mensch es hier geprüft; sonst gilt [trust].
     */
    fun revoked(b: Backup, trust: Boolean, here: (String) -> String?, revokedHere: (String) -> Set<String>): Map<String, Set<String>> =
        b.widgets.mapValues { (id, src) ->
            @Suppress("UNCHECKED_CAST") val before = b.prefs["owl"]?.get("revoked:$id") as? Set<String> ?: emptySet()
            when {
                here(id) == src -> before + revokedHere(id)
                trust -> before
                else -> RightKinds.ALL.toSet()
            }
        }
}
