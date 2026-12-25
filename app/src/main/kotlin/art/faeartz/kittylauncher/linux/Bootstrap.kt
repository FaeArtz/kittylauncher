package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.Native
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Installiert Arch Linux ARM: laden (fortsetzbar), entpacken (Rust), einrichten, Keyring. */
class Bootstrap(private val proot: Proot, private val cacheDir: File) {

    sealed interface State {
        data object Idle : State
        data class Working(val step: String, val progress: Float?, val log: List<String>) : State
        data class Failed(val message: String, val log: List<String>) : State
        data object Done : State
    }

    private val _state = MutableStateFlow<State>(if (proot.installed) State.Done else State.Idle)
    val state: StateFlow<State> = _state

    private val log = ArrayDeque<String>()
    @Volatile private var cancelled = false

    fun cancel() { cancelled = true }

    private fun report(step: String, progress: Float? = null) {
        _state.value = State.Working(step, progress, log.toList())
    }

    private fun addLog(line: String) {
        log.addLast(line)
        while (log.size > 200) log.removeFirst()
    }

    suspend fun install() = withContext(Dispatchers.IO) {
        cancelled = false
        log.clear()
        try {
            val tarball = download()
            verify(tarball)
            extract(tarball)
            tarball.delete()
            configure()
            proot.prepare()
            guest("Fork-Test", "echo forks | cat")
            guest("Schlüssel einrichten", "pacman-key --init && pacman-key --populate archlinuxarm")
            // Die Mirrorliste im Image ist Monate alt (tote Mirrors, Geo-IP landet auf hängenden)
            guest("Mirrors messen", "/usr/local/bin/kitty-mirrors")
            // Das Image selbst auch: nur das Grundsystem auf Stand bringen, keine Extra-Pakete
            guest("System aktualisieren", "pacman -Syu --noconfirm", timeoutMin = 40)
            File(proot.rootfs, Proot.INSTALLED_MARKER).apply { parentFile?.mkdirs(); writeText("1\n") }
            _state.value = State.Done
        } catch (e: Throwable) {
            _state.value = State.Failed(e.message ?: e.toString(), log.toList())
        }
    }

    private fun checkCancelled() = check(!cancelled) { "abgebrochen" }

    /** "latest" wandert: fortgesetzt wird nur, solange If-Range sagt, dass es dieselbe Datei ist. */
    private fun download(): File {
        val target = File(cacheDir, TARBALL)
        if (target.isFile) return target
        val partial = File(cacheDir, "$TARBALL.part")
        val validator = File(cacheDir, "$TARBALL.version")
        val have = if (partial.isFile && validator.isFile) partial.length() else 0L
        val free = proot.filesDir.usableSpace
        check(free > NEEDED_BYTES - have) { "Zu wenig Speicher: ${NEEDED_BYTES shr 30} GB nötig, ${free shr 30} GB frei" }
        report("Lade Arch Linux ARM", 0f)
        val conn = (URL(ROOTFS_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            if (have > 0) {
                setRequestProperty("Range", "bytes=$have-")
                setRequestProperty("If-Range", validator.readText())
            }
        }
        try {
            val code = conn.responseCode
            check(code in 200..299) { "Download: HTTP $code" }
            val resumed = code == HttpURLConnection.HTTP_PARTIAL
            val start = if (resumed) have else 0L
            val total = conn.contentLengthLong.let { if (it > 0) it + start else -1L }
            (conn.getHeaderField("ETag") ?: conn.getHeaderField("Last-Modified"))?.let(validator::writeText) ?: validator.delete()
            conn.inputStream.use { input ->
                java.io.FileOutputStream(partial, resumed).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = start
                    var last = 0L
                    while (true) {
                        checkCancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - last > 4 shl 20) {
                            last = done
                            report("Lade Arch Linux ARM: ${done shr 20} / ${if (total > 0) total shr 20 else "?"} MB",
                                if (total > 0) done.toFloat() / total else null)
                        }
                    }
                }
            }
            check(total <= 0 || partial.length() == total) { "Download abgebrochen, bitte nochmal" }
        } finally {
            conn.disconnect()
        }
        check(partial.renameTo(target)) { "Konnte Download nicht ablegen" }
        validator.delete()
        return target
    }

    /** Signatur liegt neben dem Image und wird jedes Mal frisch geholt: "latest" kann sich geändert haben. */
    private fun verify(tarball: File) {
        report("Prüfe Signatur")
        val sig = File(cacheDir, "$TARBALL.sig")
        val conn = (URL("$ROOTFS_URL.sig").openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
        }
        try {
            check(conn.responseCode in 200..299) { "Signatur: HTTP ${conn.responseCode}" }
            conn.inputStream.use { input -> sig.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        val error = Native.verifyImage(sig.path, tarball.path)
        sig.delete()
        if (error != null) {
            // Nicht wiederverwenden: beim nächsten Versuch frisch laden
            tarball.delete()
            error("Image abgelehnt: $error")
        }
    }

    private fun extract(tarball: File) {
        report("Entpacke", 0f)
        proot.rootfs.deleteRecursively()
        val total = tarball.length().coerceAtLeast(1)
        val error = Native.extractRootfs(tarball.path, proot.rootfs.path) { read, entries ->
            report("Entpacke: $entries Dateien", read.toFloat() / total)
            !cancelled
        }
        if (error != null) {
            proot.rootfs.deleteRecursively()
            // Ein kaputtes Archiv nicht ewig wiederverwenden
            if (!cancelled) tarball.delete()
            error("Entpacken: $error")
        }
    }

    private fun configure() {
        report("Richte ein")
        val root = proot.rootfs
        // resolv.conf ist im Image ein absoluter Symlink nach /run/systemd: erst löschen, sonst schreiben wir durch.
        fun write(path: String, text: String) = File(root, path).apply { delete(); parentFile?.mkdirs(); writeText(text) }
        write("etc/resolv.conf", GuestConfig.resolvConf())
        write("etc/hosts", GuestConfig.hosts())
        write("etc/locale.conf", "LANG=C.UTF-8\n")
        val conf = File(root, "etc/pacman.conf")
        conf.writeText(GuestConfig.pacmanConf(conf.readText()))
        val id = File(root, "etc/machine-id")
        GuestConfig.machineId(id.takeIf { it.isFile }?.readText()) { UUID.randomUUID().toString().replace("-", "") }
            ?.let { write("etc/machine-id", it) }
    }

    private fun guest(step: String, script: String, timeoutMin: Long = GUEST_TIMEOUT_MIN) {
        checkCancelled()
        report(step)
        addLog("$ $script")
        val process = proot.process(script).start()
        val reader = Thread {
            runCatching { process.inputStream.bufferedReader().forEachLine { addLog(it); report(step) } }
        }.apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutMin, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            error("$step hängt (mehr als $timeoutMin min)")
        }
        reader.join(1_000)
        check(process.exitValue() == 0) { "$step fehlgeschlagen (Exit ${process.exitValue()})" }
    }

    companion object {
        const val ROOTFS_URL = "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"
        private const val TARBALL = "ArchLinuxARM-aarch64-latest.tar.gz"
        /** ~830 MB Archiv + ~800 MB entpackt + Luft für pacman. */
        private const val NEEDED_BYTES = 3L shl 30
        private const val GUEST_TIMEOUT_MIN = 10L
    }
}
