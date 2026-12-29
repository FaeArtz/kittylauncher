package art.faeartz.kittylauncher.icons

import android.content.Context
import art.faeartz.kittylauncher.owl.StoreCatalog
import art.faeartz.kittylauncher.owl.StoreClient
import art.faeartz.kittylauncher.ui.tr
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Ein Pixel-Pack im Store, so wie icons.json es beschreibt. */
data class IconEntry(val id: String, val name: String, val about: String, val author: String, val version: String, val license: String, val icons: Int, val bytes: Int, val sha256: String) {
    val path get() = "icons/$id/icons.txt"
}

object IconCatalog {
    val ID = Regex("^[a-z0-9][a-z0-9-]{0,39}$")
    private val SHA = Regex("^[0-9a-f]{64}$")

    /** Wie beim Widget-Katalog: ein Eintrag, der nicht passt, fällt raus, der Rest bleibt. */
    fun parse(text: String): List<IconEntry> {
        val root = JSONObject(text)
        require(root.optInt("format") == 1) { tr("the icon store needs a newer kittylauncher") }
        val list = root.optJSONArray("packs") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            fun s(key: String) = o.optString(key).take(200)
            val e = IconEntry(s("id"), s("name").ifBlank { s("id") }, s("about"), s("author"), s("version"), s("license"), o.optInt("icons"), o.optInt("bytes", -1), s("sha256"))
            e.takeIf { ID.matches(it.id) && o.optString("path") == it.path && SHA.matches(it.sha256) && it.bytes in 1..PixelPack.MAX_BYTES }
        }.distinctBy { it.id }
    }

    /** Aus dem Namen eines eigenen Packs ein Ordnername; null, wenn nichts Brauchbares übrig bleibt. */
    fun idOf(name: String): String? = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trimEnd('-').takeIf(ID::matches)
}

/** Pixel-Packs aus dem Store und vom Handy. Beide liegen als Text in files/icons/, eigene mit [OWN] vorne. */
class IconStore(context: Context, private val client: StoreClient) {
    private val dir = File(context.filesDir, "icons")
    private var last: Pair<String, PixelPack>? = null

    class Saved(val id: String, val pack: PixelPack, val sha256: String) { val own get() = id.startsWith(OWN) }

    private fun file(id: String) = File(dir, "$id.txt").takeIf { IconCatalog.ID.matches(id.removePrefix(OWN)) }

    fun saved(): List<Saved> = dir.listFiles { f -> f.extension == "txt" }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
        runCatching { f.readBytes().let { Saved(f.nameWithoutExtension, PixelPack.parse(it.toString(Charsets.UTF_8)), StoreCatalog.sha256(it)) } }.getOrNull()
    }

    /** Das Pack zur Wahl in den Einstellungen und ein Name, der sich mit seinem Inhalt ändert; null, wenn es weg oder kaputt ist (IO). */
    @Synchronized fun open(choice: String?): Pair<String, PixelPack>? {
        val f = choice?.takeIf { it.startsWith(PREFIX) }?.let { file(it.removePrefix(PREFIX)) }?.takeIf { it.isFile } ?: return null
        val name = "$choice@${f.lastModified()}-${f.length()}"
        return last?.takeIf { it.first == name } ?: runCatching { name to PixelPack.parse(f.readText()) }.getOrNull()?.also { last = it }
    }

    suspend fun catalog(): List<IconEntry> = withContext(Dispatchers.IO) { IconCatalog.parse(client.fetch("icons.json", StoreCatalog.MAX_CATALOG).toString(Charsets.UTF_8)) }

    /** Lädt ein Pack und prüft Summe und Inhalt; gespeichert ist es damit noch nicht. */
    suspend fun download(e: IconEntry): Pair<String, PixelPack> = withContext(Dispatchers.IO) {
        val data = client.fetch(e.path, PixelPack.MAX_BYTES)
        check(data.size == e.bytes && StoreCatalog.sha256(data) == e.sha256) { tr("the file does not match its checksum") }
        data.toString(Charsets.UTF_8).let { it to PixelPack.parse(it) }
    }

    fun save(id: String, text: String) {
        val to = requireNotNull(file(id)) { "bad name" }
        dir.mkdirs()
        val part = File(dir, "$id.part")
        part.writeText(text)
        check(part.renameTo(to)) { tr("could not save it") }
    }

    /** Nimmt eine Datei vom Handy an; gibt ihre ID zurück. */
    fun import(text: String): String {
        val name = PixelPack.parse(text).name
        val id = OWN + requireNotNull(IconCatalog.idOf(name)) { tr("the name needs letters from a to z or numbers") }
        save(id, text)
        return id
    }

    fun text(id: String): String? = file(id)?.takeIf { it.isFile }?.readText()
    fun delete(id: String) { file(id)?.delete() }

    companion object {
        /** So steht ein geladenes Pack in den Einstellungen: "iconstore:<id>". */
        const val PREFIX = "iconstore:"
        const val OWN = "own_"
        const val REPO = "https://github.com/FaeArtz/kittylauncher-widgets"
        const val HELP = "$REPO/blob/main/icons/README.md"

        /** GitHub-Seite, auf der man die Datei einreicht: GitHub legt selbst eine Kopie an und fragt nach dem Pull Request. */
        fun upload(id: String) = "$REPO/new/main/icons/${id.removePrefix(OWN)}?filename=icons.txt"
    }
}
