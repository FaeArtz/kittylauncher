package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.os.SystemClock
import android.util.Base64
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

/**
 * Bilder eines Widgets: `asset:name` aus der Datei, `~/bild.png` aus Linux, `https://…`, `app:paket`, `art:…` (Cover).
 * [get] geht mitten im Zeichnen: es lädt nebenher, und wer gelesen hat, zeichnet neu, sobald das Bild da ist.
 */
class OwlImages(private val scope: CoroutineScope, private val load: suspend (String) -> ImageBitmap?) {
    private val loaded = mutableStateMapOf<String, ImageBitmap>()
    /** Zuletzt gebraucht bzw. zuletzt versucht, in Uptime-Millisekunden. Nur auf dem Hauptthread. */
    private val used = HashMap<String, Long>()
    private val tried = HashMap<String, Long>()

    fun get(src: String): ImageBitmap? {
        if (src.isEmpty() || src == "…") return null
        val now = SystemClock.uptimeMillis()
        used[src] = now
        val there = loaded[src]
        if (there == null && now - (tried[src] ?: -RETRY_MS) >= RETRY_MS) {
            tried[src] = now
            scope.launch {
                val b = load(src)
                withContext(Dispatchers.Main) { if (b != null) { loaded[src] = b; trim() } }
            }
        }
        return there
    }

    /** Über dem Budget zuerst weg, was am längsten nicht gezeichnet wurde; was gerade zu sehen ist, bleibt. */
    private fun trim() {
        val now = SystemClock.uptimeMillis()
        var sum = loaded.values.sumOf { it.width.toLong() * it.height * 4 }
        for (k in loaded.keys.sortedBy { used[it] ?: 0 }) {
            if (sum <= BUDGET || now - (used[k] ?: 0) < 3000) break
            loaded.remove(k)?.let { sum -= it.width.toLong() * it.height * 4 }
            tried.remove(k); used.remove(k)
        }
    }

    /** Nach geänderten Rechten alles neu fragen. */
    fun forget() { loaded.clear(); tried.clear(); used.clear() }

    companion object {
        private const val RETRY_MS = 30_000L
        private const val BUDGET = 48L shl 20
        const val MAX_SIDE = 1024
        const val MAX_BYTES = 8 shl 20
        private const val DAY = 24 * 3_600_000L
        private const val MAX_CACHE = 48L shl 20

        fun decode(data: ByteArray): ImageBitmap {
            val head = String(data, 0, minOf(data.size, 512), Charsets.UTF_8)
            if ("<svg" in head || head.trimStart().startsWith("<?xml")) {
                val svg = SVG.getFromInputStream(data.inputStream())
                val ratio = svg.documentAspectRatio.takeIf { it > 0 } ?: 1f
                val w = if (ratio >= 1) 512 else (512 * ratio).toInt().coerceAtLeast(1)
                val h = if (ratio >= 1) (512 / ratio).toInt().coerceAtLeast(1) else 512
                svg.setDocumentWidth("100%"); svg.setDocumentHeight("100%")
                return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }.asImageBitmap()
            }
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = maxOf(info.size.width, info.size.height)
                if (side > MAX_SIDE) d.setTargetSize(maxOf(1, info.size.width * MAX_SIDE / side), maxOf(1, info.size.height * MAX_SIDE / side))
            }.asImageBitmap()
        }

        fun base64(text: String): ByteArray = Base64.decode(text, Base64.DEFAULT)

        /** Aus dem Netz, einen Tag lang aus dem Zwischenspeicher; ohne Netz auch länger. */
        fun fetch(context: Context, url: String): ByteArray {
            val dir = File(context.cacheDir, "owl-images").apply { mkdirs() }
            val f = File(dir, StoreCatalog.sha256(url.toByteArray()))
            if (f.isFile && System.currentTimeMillis() - f.lastModified() < DAY) return f.readBytes()
            return try {
                download(url).also { data ->
                    val tmp = File.createTempFile("img", null, dir)
                    tmp.writeBytes(data)
                    tmp.renameTo(f)
                    var sum = 0L
                    dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach { sum += it.length(); if (sum > MAX_CACHE) it.delete() }
                }
            } catch (e: java.io.IOException) {
                if (f.isFile) f.readBytes() else throw e
            }
        }

        private fun download(url: String): ByteArray {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", "kittylauncher")
                if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
                return c.inputStream.use { readCapped(it) }
            } finally {
                c.disconnect()
            }
        }

        fun readCapped(input: java.io.InputStream): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) return out.toByteArray()
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) throw java.io.IOException(tr("the image is over 8 MB"))
            }
        }
    }
}
