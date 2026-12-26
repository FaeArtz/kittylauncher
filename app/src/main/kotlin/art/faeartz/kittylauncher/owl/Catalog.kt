package art.faeartz.kittylauncher.owl

import android.content.Context
import java.io.File

/** Ein Widget, das man hinzufügen kann: mitgeliefert (assets/widgets) oder importiert (files/widgets). */
data class CatalogEntry(val id: String, val title: String, val source: String, val bundled: Boolean)

class Catalog(private val context: Context) {
    val userDir = File(context.filesDir, "widgets")

    fun entries(): List<CatalogEntry> {
        val bundled = context.assets.list("widgets").orEmpty().filter { it.endsWith(".owl") }.sorted().map { f ->
            val src = context.assets.open("widgets/$f").bufferedReader().use { it.readText() }
            CatalogEntry("asset:$f", title(src, f), src, bundled = true)
        }
        val user = userDir.listFiles { f -> f.extension == "owl" }.orEmpty().sortedBy { it.name }.map { f ->
            val src = f.readText()
            CatalogEntry("file:${f.name}", title(src, f.name), src, bundled = false)
        }
        return bundled + user
    }

    fun source(id: String): String? = when {
        id.startsWith("asset:") -> runCatching { context.assets.open("widgets/${id.removePrefix("asset:")}").bufferedReader().use { it.readText() } }.getOrNull()
        id.startsWith("file:") -> File(userDir, id.removePrefix("file:")).takeIf { it.isFile }?.readText()
        else -> null
    }

    /** Eine .owl-Datei übernehmen (Dateiauswahl); gibt die neue Katalog-ID zurück. */
    fun import(name: String, text: String): String {
        userDir.mkdirs()
        val safe = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").let { if (it.endsWith(".owl")) it else "$it.owl" }
        File(userDir, safe).writeText(text)
        return "file:$safe"
    }

    companion object {
        /** `widget "name" {` → name, sonst der Dateiname. */
        fun title(src: String, file: String): String =
            Regex("""^\s*(?:widget|face|app|panel)\s+"([^"]+)"""", RegexOption.MULTILINE).find(src)?.groupValues?.get(1) ?: file.removeSuffix(".owl")
    }
}
