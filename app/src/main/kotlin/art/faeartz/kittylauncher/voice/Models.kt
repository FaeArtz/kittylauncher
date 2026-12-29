package art.faeartz.kittylauncher.voice

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Whisper-Modelle (MIT) in der gepackten Fassung von whisper.cpp, fest auf einen Stand und seine Prüfsumme gelegt. */
enum class Model(val id: String, label: String, about: String, val size: Long, val sha256: String) {
    SMALL("small-q5_1", "good", "190 mb, understands most sentences right", 190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
    BASE("base-q5_1", "quick", "60 mb, for older phones, more mistakes outside english", 59_707_625, "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val aboutEnglish = about
    val about: String get() = tr(aboutEnglish)

    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/$REVISION/ggml-$id.bin"

    companion object {
        private const val REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1"
        fun byId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** Lädt Modelle nach files/whisper, setzt abgebrochene Downloads fort und nimmt nur, was zur Prüfsumme passt. */
class Models(context: Context, private val scope: CoroutineScope) {
    private val dir = File(context.filesDir, "whisper")
    /** 0–1 beim Laden. */
    val progress = mutableStateMapOf<Model, Float>()
    var error by mutableStateOf<String?>(null); private set
    var installed by mutableStateOf(Model.entries.filter { file(it).isFile }.toSet()); private set
    private val jobs = mutableMapOf<Model, Job>()

    fun file(m: Model) = File(dir, "${m.id}.bin")
    private fun part(m: Model) = File(dir, "${m.id}.part")

    fun download(m: Model, onDone: () -> Unit = {}) {
        if (jobs[m]?.isActive == true || m in installed) return
        error = null
        progress[m] = 0f
        jobs[m] = scope.launch(Dispatchers.IO) {
            try {
                fetch(m) { p -> ensureActive(); progress[m] = p }
                installed = installed + m
                onDone()
            } catch (e: IOException) {
                error = tr("download failed: {}. tap to go on.", e.message ?: e.javaClass.simpleName)
            } finally {
                progress.remove(m)
            }
        }
    }

    fun cancel(m: Model) { jobs.remove(m)?.cancel() }

    fun delete(m: Model) {
        cancel(m)
        file(m).delete(); part(m).delete()
        installed = installed - m
    }

    private fun fetch(m: Model, onProgress: (Float) -> Unit) {
        dir.mkdirs()
        val part = part(m)
        if (part.length() > m.size) part.delete()
        if (dir.usableSpace < m.size - part.length() + 50_000_000) throw IOException(tr("not enough free space"))
        if (part.length() < m.size) {
            val c = URL(m.url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "kittylauncher")
            val have = part.length()
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            try {
                val code = c.responseCode
                if (code != 200 && code != 206) throw IOException(tr("server says {}", code))
                // 200 trotz Range: der Server fängt von vorn an, also wir auch
                val append = code == 206
                var done = if (append) have else 0L
                c.inputStream.use { input ->
                    java.io.FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done > m.size) throw IOException(tr("file is bigger than expected"))
                            onProgress(done.toFloat() / m.size)
                        }
                    }
                }
            } finally { c.disconnect() }
        }
        if (part.length() != m.size) throw IOException(tr("connection ended early"))
        if (sha256(part) != m.sha256) { part.delete(); throw IOException(tr("checksum does not match")) }
        if (!part.renameTo(file(m))) throw IOException(tr("can't save the model"))
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
