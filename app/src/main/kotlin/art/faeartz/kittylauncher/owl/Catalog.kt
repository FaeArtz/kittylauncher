package art.faeartz.kittylauncher.owl

import android.content.Context
import java.io.File

/** Ein Widget, das man hinzufügen kann: mitgeliefert (assets/widgets), importiert (files/widgets) oder aus dem Store. */
data class CatalogEntry(val id: String, val title: String, val source: String, val bundled: Boolean, val fromStore: Boolean = false)

class Catalog(private val context: Context, private val store: StoreClient) {
    val userDir = File(context.filesDir, "widgets")

    fun entries(): List<CatalogEntry> {
        val bundled = context.assets.list("widgets").orEmpty().filter { it.endsWith(".owl") }.sorted().map { f ->
            val src = WidgetLang.of(context, f, context.assets.open("widgets/$f").bufferedReader().use { it.readText() })
            CatalogEntry("asset:$f", title(src, f), src, bundled = true)
        }
        val user = userDir.listFiles { f -> f.extension == "owl" }.orEmpty().sortedBy { it.name }.map { f ->
            val src = f.readText()
            CatalogEntry("file:${f.name}", title(src, f.name), src, bundled = false)
        }
        val fromStore = store.installed().mapNotNull { (id, name) ->
            store.source(id)?.let { CatalogEntry("store:$id", name, it, bundled = false, fromStore = true) }
        }
        return NativeWidget.ALL.map { CatalogEntry(it.id, it.title, "", bundled = true) } + bundled + fromStore + user
    }

    fun source(id: String): String? = when {
        id.startsWith("asset:") -> id.removePrefix("asset:").let { f -> runCatching { WidgetLang.of(context, f, context.assets.open("widgets/$f").bufferedReader().use { it.readText() }) }.getOrNull() }
        id.startsWith("file:") -> File(userDir, id.removePrefix("file:")).takeIf { it.isFile }?.readText()
        id.startsWith("store:") -> store.source(id.removePrefix("store:"))
        else -> null
    }

    /** Eine .owl-Datei übernehmen (Dateiauswahl); gibt die neue Katalog-ID zurück. */
    fun import(name: String, text: String): String {
        userDir.mkdirs()
        val safe = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").let { if (it.endsWith(".owl")) it else "$it.owl" }
        File(userDir, safe).writeText(text)
        return "file:$safe"
    }

    /** Importierte Datei löschen; Mitgeliefertes bleibt. */
    fun forget(id: String) { fileOf(userDir, id)?.delete() }

    companion object {
        /** Die Datei zu `file:name.owl`, nie außerhalb von [dir]. */
        fun fileOf(dir: File, id: String): File? = id.removePrefix("file:").takeIf { id.startsWith("file:") && it.endsWith(".owl") && '/' !in it }?.let { File(dir, it) }


        /** `widget "name" {` → name, sonst der Dateiname. */
        fun title(src: String, file: String): String =
            Regex("""^\s*(?:widget|face|app|panel)\s+"([^"]+)"""", RegexOption.MULTILINE).find(src)?.groupValues?.get(1) ?: file.removeSuffix(".owl")
    }
}
