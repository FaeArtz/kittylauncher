package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import art.faeartz.kittylauncher.linux.GuestFs
import art.faeartz.kittylauncher.linux.Proot
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Ergebnis eines Laufs, wie die Rust-Seite es in `setSource` erwartet. */
data class SourceOutput(val out: String, val err: String = "", val code: Int = 0)

/** Führt Widget-Quellen aus. Ohne Rechte-Prüfung: die passiert vor dem Hinzufügen (RightsDialog). */
class Sources(private val context: Context, private val proot: Proot) {
    /** `cmd("…")` im Arch; 124 = Zeit abgelaufen, wie `timeout`. */
    fun cmd(command: String, timeoutSec: Double): SourceOutput {
        if (!proot.installed) return SourceOutput("", tr("Linux is not set up yet"), 127)
        proot.prepare()
        val p = runCatching { proot.widgetProcess(command).start() }.getOrElse { return SourceOutput("", it.message ?: "start", 127) }
        p.outputStream.close()
        val out = StringBuilder()
        val err = StringBuilder()
        val readers = listOf(
            Thread { readCapped(p.inputStream, out) },
            Thread { readCapped(p.errorStream, err) },
        ).onEach { it.isDaemon = true; it.start() }
        val done = p.waitFor((timeoutSec * 1000).toLong(), TimeUnit.MILLISECONDS)
        if (!done) {
            p.destroyForcibly()
            readers.forEach { it.join(500) }
            return SourceOutput(out.toString(), tr("timed out after {} s", timeoutSec.toInt()), 124)
        }
        readers.forEach { it.join(2000) }
        if (out.length >= MAX_OUT) return SourceOutput("", tr("the output is over 4 MB"), 1)
        return SourceOutput(out.toString(), err.toString(), p.exitValue())
    }

    private fun readCapped(input: java.io.InputStream, into: StringBuilder) {
        input.bufferedReader().use { r ->
            val buf = CharArray(8192)
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                synchronized(into) { if (into.length < MAX_OUT) into.append(buf, 0, minOf(n, MAX_OUT - into.length)) }
            }
        }
    }

    /** `http("https://…")`, höchstens 1 MB. Nur https: die Rust-Seite prüft feste URLs schon beim Laden. */
    fun http(url: String, headers: JSONObject?, timeoutSec: Double): SourceOutput {
        if (!url.startsWith("https://")) return SourceOutput("", tr("only https:// addresses are fetched"), 0)
        return runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = (timeoutSec * 1000).toInt()
            c.readTimeout = (timeoutSec * 1000).toInt()
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "kittylauncher")
            headers?.keys()?.forEach { k -> c.setRequestProperty(k, headers.optString(k)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val bytes = stream?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_HTTP) error(tr("the response is over 1 MB"))
                }
                out.toByteArray()
            } ?: ByteArray(0)
            c.disconnect()
            SourceOutput(String(bytes, Charsets.UTF_8), if (code in 200..299) "" else "HTTP $code", code)
        }.getOrElse { SourceOutput("", it.message ?: tr("fetch failed"), 0) }
    }

    /** `file("~/…")` im Arch; fehlend = "". */
    fun file(path: String): Pair<SourceOutput, Long> {
        val guest = if (path.startsWith("~/")) proot.home + path.drop(1) else path
        val f = GuestFs.resolve(proot.rootfs, guest) ?: return SourceOutput("") to 0L
        if (!f.isFile) return SourceOutput("") to 0L
        val text = runCatching { f.inputStream().use { readCapped(it, MAX_HTTP).toString(Charsets.UTF_8) } }.getOrDefault("")
        return SourceOutput(text) to f.lastModified()
    }

    fun fileStamp(path: String): Long {
        val guest = if (path.startsWith("~/")) proot.home + path.drop(1) else path
        return GuestFs.resolve(proot.rootfs, guest)?.lastModified() ?: 0L
    }

    /** `android.*`: was es schon gibt; der Rest ist null, bis es eingebaut ist. */
    fun android(name: String): Any? = when (name) {
        "battery" -> {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i == null) null else {
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                JSONObject()
                    .put("level", level * 100 / scale)
                    .put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
                    .put("temperature", i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
            }
        }
        "media" -> Media.state(context)
        "calendar" -> PhoneCalendar.state(context)
        "modes" -> JSONObject().put("saver", context.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode)
        else -> null
    }

    /** Eine Datei als Bild; null, wenn es sie nicht gibt. */
    fun bytes(path: String): ByteArray? {
        val guest = if (path.startsWith("~/")) proot.home + path.drop(1) else path
        return GuestFs.resolve(proot.rootfs, guest)?.takeIf { it.isFile }?.inputStream()?.use { OwlImages.readCapped(it) }
    }

    companion object {
        const val MAX_OUT = 4 shl 20
        const val MAX_HTTP = 1 shl 20
        /** Quellen, die kittylauncher schon kann; andere bleiben null. */
        val SUPPORTED = setOf("cmd", "http", "file", "clock", "android.battery", "android.media", "android.calendar", "android.modes")
    }
}

/** Höchstens [max] Bytes; readNBytes gibt es erst ab Android 13. */
internal fun readCapped(input: java.io.InputStream, max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) {
        val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
