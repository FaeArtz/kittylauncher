package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Der Widget-Store: catalog.json und die Widgets aus FaeArtz/kittylauncher-widgets (oder einer anderen Adresse aus
 * den Einstellungen). Nur https. Jede Datei wird gegen die Prüfsumme aus dem Katalog geprüft, installierte liegen
 * unter files/widgets/store/<id>.owl mit Version und Prüfsumme daneben.
 */
class StoreClient(private val context: Context) {
    private val dir = File(context.filesDir, "widgets/store")
    private val cache = File(context.filesDir, "store-catalog.json")
    private val prefs = context.getSharedPreferences("owl", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("storeUrl", null) ?: DEFAULT_URL
        set(v) { prefs.edit().putString("storeUrl", v.trim().let { if (it.endsWith("/")) it else "$it/" }).apply() }

    /** Was beim letzten Besuch im Store stand; null vor dem ersten. */
    var seen: Set<String>?
        get() = prefs.getStringSet("storeSeen", null)?.toSet()
        set(v) { prefs.edit().putStringSet("storeSeen", v).apply() }

    /** Debug-Builds lesen aus files/store-test/, wenn es den Ordner gibt: so lässt sich der Store testen, solange das Repo privat ist. */
    private val testDir: File? get() = File(context.filesDir, "store-test").takeIf {
        it.isDirectory && (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    /** Katalog frisch laden; ohne Netz der zuletzt geladene, mit [offline] = true. */
    data class Result(val entries: List<StoreEntry>, val offline: Boolean, val error: String?)

    suspend fun catalog(): Result = withContext(Dispatchers.IO) {
        try {
            val text = fetch("catalog.json", StoreCatalog.MAX_CATALOG).toString(Charsets.UTF_8)
            val list = StoreCatalog.parse(text)
            cache.writeText(text)
            Result(list, offline = false, error = null)
        } catch (e: Exception) {
            val old = runCatching { StoreCatalog.parse(cache.readText()) }.getOrNull()
            Result(old.orEmpty(), offline = old != null, error = e.message ?: e.toString())
        }
    }

    /** Lädt und prüft ein Widget; der Text, wenn alles passt. */
    suspend fun download(e: StoreEntry): String = withContext(Dispatchers.IO) {
        val data = fetch(e.path, StoreCatalog.MAX_WIDGET)
        StoreCatalog.verify(e, data)?.let { error("${e.name}: $it") }
        data.toString(Charsets.UTF_8)
    }

    /** Vorschaubild, einmal geladen liegt es unter seiner Prüfsumme im Cache. null, wenn es keins gibt oder etwas nicht passt. */
    suspend fun preview(e: StoreEntry): androidx.compose.ui.graphics.ImageBitmap? = withContext(Dispatchers.IO) {
        val p = e.preview ?: return@withContext null
        val f = File(File(context.cacheDir, "store-previews").apply { mkdirs() }, p.sha256)
        fun ok(d: ByteArray) = d.size == p.bytes && StoreCatalog.sha256(d) == p.sha256
        runCatching {
            val data = f.takeIf { it.isFile }?.readBytes()?.takeIf(::ok)
                ?: fetch(p.path, StoreCatalog.MAX_PREVIEW).also { check(ok(it)) { tr("checksum does not match") }; f.writeBytes(it) }
            OwlImages.decode(data)
        }.getOrNull()
    }

    fun install(e: StoreEntry, text: String) {
        dir.mkdirs()
        File(dir, "${e.id}.owl").writeText(text)
        File(dir, "${e.id}.json").writeText(JSONObject().put("version", e.version).put("sha256", e.sha256).put("name", e.name).toString())
    }

    fun uninstall(id: String) {
        File(dir, "$id.owl").delete()
        File(dir, "$id.json").delete()
    }

    fun installedSha(id: String): String? = runCatching { JSONObject(File(dir, "$id.json").readText()).optString("sha256") }.getOrNull()

    fun isInstalled(id: String) = File(dir, "$id.owl").isFile

    fun source(id: String): String? = File(dir, "$id.owl").takeIf { it.isFile }?.readText()

    /** Installierte Store-Widgets: id → Name. */
    fun installed(): List<Pair<String, String>> = dir.listFiles { f -> f.extension == "owl" }.orEmpty().sortedBy { it.name }.map { f ->
        val id = f.nameWithoutExtension
        id to (runCatching { JSONObject(File(dir, "$id.json").readText()).optString("name") }.getOrNull()?.ifBlank { null } ?: id)
    }

    /** Eine Datei aus dem Store; auch die Pixel-Packs kommen hier durch (IO). */
    fun fetch(path: String, max: Int): ByteArray {
        testDir?.let { t ->
            val f = File(t, path).canonicalFile
            check(f.path.startsWith(t.canonicalPath + File.separator)) { tr("path outside the store") }
            check(f.length() <= max) { tr("too big") }
            return f.readBytes()
        }
        val url = URL(baseUrl + path)
        check(url.protocol == "https") { tr("store only over https") }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json, text/plain")
        }
        try {
            val code = conn.responseCode
            check(code == 200) { if (code == 404) tr("store not found") else "Store: HTTP $code" }
            check(conn.contentLengthLong <= max) { tr("too big") }
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    check(out.size() <= max) { tr("too big") }
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val DEFAULT_URL = "https://raw.githubusercontent.com/FaeArtz/kittylauncher-widgets/main/"
    }
}

/** Entzogene Rechte pro Widget (Katalog-ID); gilt für alle Kacheln dieses Widgets. */
class Permissions(context: Context) {
    private val prefs = context.getSharedPreferences("owl", Context.MODE_PRIVATE)

    fun revoked(widget: String): Set<String> = prefs.getStringSet("revoked:$widget", null).orEmpty()

    fun allowed(widget: String, cat: String?): Boolean = cat == null || cat !in revoked(widget)

    fun set(widget: String, cat: String, allowed: Boolean) {
        val now = revoked(widget).toMutableSet().apply { if (allowed) remove(cat) else add(cat) }
        prefs.edit().putStringSet("revoked:$widget", now).apply()
    }

    fun forget(widget: String) = prefs.edit().remove("revoked:$widget").remove("termux:$widget").apply()

    /** Befehle dieses Widgets in Termux statt im Arch (pro Widget, aus). */
    fun termux(widget: String): Boolean = prefs.getBoolean("termux:$widget", false)
    fun setTermux(widget: String, on: Boolean) = prefs.edit().putBoolean("termux:$widget", on).apply()
}
