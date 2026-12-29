package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import org.json.JSONObject
import java.security.MessageDigest

/** Ein Widget im Store, so wie catalog.json es beschreibt. */
data class StoreEntry(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val license: String,
    val author: String,
    val w: Int,
    val h: Int,
    val path: String,
    val bytes: Int,
    val sha256: String,
    /** Nur zur Anzeige vorher; nach dem Download rechnet die App sie selbst aus dem Quelltext. */
    val rights: JSONObject,
    /** Bild von der Kachel, wenn es eins gibt. */
    val preview: StorePreview? = null,
    /** Kategorie fürs Regal, leer = keine. */
    val category: String = "",
)

/** Vorschaubild eines Widgets, wie die Datei selbst mit Größe und Prüfsumme. */
data class StorePreview(val path: String, val bytes: Int, val sha256: String)

object StoreCatalog {
    const val MAX_CATALOG = 1 shl 20
    const val MAX_WIDGET = 256 * 1024
    const val MAX_PREVIEW = 512 * 1024
    private val ID = Regex("^[a-z0-9][a-z0-9-]{0,39}$")
    private val CATEGORY = Regex("^[a-z][a-z &-]{0,19}$")
    private val SHA = Regex("^[0-9a-f]{64}$")

    /**
     * Liest catalog.json. Einträge, die nicht passen, fallen raus statt den ganzen Store zu sperren: falsche ID,
     * ein Pfad, der woanders hinzeigt als widgets/<id>/widget.owl, keine gültige Prüfsumme, zu groß.
     */
    fun parse(text: String): List<StoreEntry> {
        val root = JSONObject(text)
        require(root.optInt("format") == 1) { tr("unknown catalog format {}", root.opt("format")) }
        val list = root.optJSONArray("widgets") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            val sha = o.optString("sha256")
            val bytes = o.optInt("bytes", -1)
            if (!ID.matches(id) || o.optString("path") != "widgets/$id/widget.owl" || !SHA.matches(sha) || bytes !in 1..MAX_WIDGET) {
                return@mapNotNull null
            }
            val size = o.optJSONArray("size")
            StoreEntry(
                id = id,
                name = o.optString("name").ifBlank { id },
                description = o.optString("description"),
                version = o.optString("version"),
                license = o.optString("license"),
                author = o.optString("author"),
                w = size?.optDouble(0, 2.0)?.toInt()?.coerceIn(1, 4) ?: 2,
                h = size?.optDouble(1, 2.0)?.toInt()?.coerceIn(1, 8) ?: 2,
                path = "widgets/$id/widget.owl",
                bytes = bytes,
                sha256 = sha,
                rights = o.optJSONObject("rights") ?: JSONObject(),
                preview = o.optJSONObject("preview")?.let { preview(id, it) },
                category = o.optString("category").takeIf(CATEGORY::matches).orEmpty(),
            )
        }.distinctBy { it.id }
    }

    /** Ein Bild, das nicht passt, lässt nur das Bild weg, nicht das Widget. */
    private fun preview(id: String, o: JSONObject): StorePreview? {
        val sha = o.optString("sha256")
        val bytes = o.optInt("bytes", -1)
        if (o.optString("path") != "widgets/$id/preview.png" || !SHA.matches(sha) || bytes !in 1..MAX_PREVIEW) return null
        return StorePreview("widgets/$id/preview.png", bytes, sha)
    }

    fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    /** null, wenn die geladene Datei die aus dem Katalog ist; sonst warum nicht. */
    fun verify(e: StoreEntry, data: ByteArray): String? = when {
        data.size != e.bytes -> tr("wrong size ({} instead of {} bytes)", data.size, e.bytes)
        sha256(data) != e.sha256 -> tr("checksum does not match")
        else -> null
    }
}

/**
 * Rechte in vier Gruppen, die man einem Widget einzeln wieder entziehen kann. Was darin landet, kommt aus
 * der Engine (Program::rights), die Gruppen entscheiden, was die App bei entzogenem Recht verweigert.
 */
object RightKinds {
    const val SHELL = "shell"
    const val NET = "net"
    const val FILES = "files"
    const val ANDROID = "android"
    val ALL = listOf(SHELL, NET, FILES, ANDROID)

    fun label(cat: String) = when (cat) {
        SHELL -> tr("commands in arch")
        NET -> tr("network")
        FILES -> tr("files in arch")
        ANDROID -> tr("phone data")
        else -> cat
    }

    /** Gruppe einer Quelle (`sources`-Eintrag `kind`), null = braucht kein Recht (clock). */
    fun ofSource(kind: String): String? = when {
        kind == "cmd" || kind == "stream" -> SHELL
        kind == "http" || kind == "ws" -> NET
        kind == "file" -> FILES
        kind.startsWith("android.") -> ANDROID
        else -> null
    }

    /** Gruppe einer Aktion, null = braucht keins. */
    fun ofAction(name: String): String? = when (name) {
        "run", "terminal" -> SHELL
        "post", "send", "web" -> NET
        "media", "calendar" -> ANDROID
        else -> null
    }

    private fun list(r: JSONObject, k: String): List<String> =
        r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()

    /** Welche Gruppen ein Widget laut seinen Rechten überhaupt nutzt. */
    fun used(r: JSONObject): List<String> = buildList {
        if (list(r, "commands").isNotEmpty() || list(r, "actions").any { ofAction(it) == SHELL }) add(SHELL)
        if (list(r, "hosts").isNotEmpty() || list(r, "pages").isNotEmpty() || list(r, "actions").any { ofAction(it) == NET }) add(NET)
        if (list(r, "files").isNotEmpty()) add(FILES)
        if (list(r, "android").isNotEmpty() || list(r, "actions").any { ofAction(it) == ANDROID }) add(ANDROID)
    }

    /** Was in [new] dazukommt, das in [old] nicht stand: bei einem Update fragt die App dann noch einmal. */
    fun added(old: JSONObject, new: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in listOf("commands", "hosts", "pages", "files", "android", "actions")) {
            val extra = list(new, k) - list(old, k).toSet()
            if (extra.isNotEmpty()) out.put(k, org.json.JSONArray(extra))
        }
        return out
    }
}
