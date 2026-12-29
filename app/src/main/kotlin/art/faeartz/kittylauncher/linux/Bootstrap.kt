package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.ui.tr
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

    /** Nach einem Fehler zurück zur Auswahl (anderer Name, andere Pakete); schon Entpacktes bleibt. */
    fun changeChoice() { if (_state.value is State.Failed) _state.value = State.Idle }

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

    /** Auswahl aus dem Setup; bleibt für "nochmal" stehen, solange die App läuft (Passwort nur im Speicher). */
    @Volatile var choice: SetupChoice? = null
    @Volatile var groups: List<PackageGroup> = emptyList()

    suspend fun install() = withContext(Dispatchers.IO) {
        val choice = choice ?: SetupChoice()
        cancelled = false
        log.clear()
        try {
            // Ist schon entpackt, setzt ein neuer Versuch danach an: Scheitert ein späterer Schritt,
            // muss weder das Archiv neu geladen noch neu entpackt werden.
            val extracted = File(proot.rootfs, EXTRACTED_MARKER)
            if (!extracted.isFile) {
                val tarball = download()
                verify(tarball)
                extract(tarball)
                extracted.apply { parentFile?.mkdirs(); writeText("1\n") }
                tarball.delete()
            }
            configure()
            proot.prepare()
            guest(tr("Fork test"), "echo forks | cat")
            guest(tr("Setting up keys"), "pacman-key --init && pacman-key --populate archlinuxarm")
            // Die Mirrorliste im Image ist Monate alt (tote Mirrors, Geo-IP landet auf hängenden)
            guest(tr("Measuring mirrors"), "/usr/local/bin/kitty-mirrors")
            // Kernel, Firmware und Initramfs braucht unter proot niemand: 1,3 GB, und mkinitcpio
            // würde bei jedem Update minutenlang ein Initramfs bauen.
            guest(tr("Removing kernel and firmware"), TRIM_SCRIPT)
            // Das Image selbst auch: nur das Grundsystem auf Stand bringen, keine Extra-Pakete
            guest(tr("Updating the system"), "pacman -Syu --noconfirm && rm -rf /var/cache/pacman/pkg/*", timeoutMin = 40)
            // Nur was ausgewählt wurde (plus sudo, wenn ein Benutzer sudo haben soll)
            val install = choice.packages + choice.extraPackages
            if (install.isNotEmpty()) {
                guest(tr("Installing packages"), Packages.command(install, emptySet(), groups, confirm = false) + " && rm -rf /var/cache/pacman/pkg/*", timeoutMin = 60)
            }
            if (choice.user != null) {
                guest(tr("Creating user {}", choice.user), choice.userScript(), input = if (choice.sudo == Sudo.PASS) choice.password + "\n" else null)
            }
            File(proot.rootfs, Proot.INSTALLED_MARKER).apply { parentFile?.mkdirs(); writeText("1\n") }
            _state.value = State.Done
        } catch (e: kotlinx.coroutines.CancellationException) {
            _state.value = State.Failed("cancelled", log.toList())
            throw e
        } catch (e: Throwable) {
            _state.value = State.Failed(e.message ?: e.toString(), log.toList())
        }
    }

    private fun checkCancelled() = check(!cancelled) { "cancelled" }

    /** "latest" wandert: fortgesetzt wird nur, solange If-Range sagt, dass es dieselbe Datei ist. */
    private fun download(): File {
        val target = File(cacheDir, TARBALL)
        if (target.isFile) return target
        val partial = File(cacheDir, "$TARBALL.part")
        val validator = File(cacheDir, "$TARBALL.version")
        val have = if (partial.isFile && validator.isFile) partial.length() else 0L
        val free = proot.filesDir.usableSpace
        check(free > NEEDED_BYTES - have) { tr("Not enough storage: {} GB needed, {} GB free", NEEDED_BYTES shr 30, free shr 30) }
        report("Downloading Arch Linux ARM", 0f)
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
                            report("Downloading Arch Linux ARM: ${done shr 20} / ${if (total > 0) total shr 20 else "?"} MB",
                                if (total > 0) done.toFloat() / total else null)
                        }
                    }
                }
            }
            check(total <= 0 || partial.length() == total) { tr("Download interrupted, please try again") }
        } finally {
            conn.disconnect()
        }
        check(partial.renameTo(target)) { tr("Could not store the download") }
        validator.delete()
        return target
    }

    /** Signatur liegt neben dem Image und wird jedes Mal frisch geholt: "latest" kann sich geändert haben. */
    private fun verify(tarball: File) {
        report(tr("Checking signature"), 0f)
        val sig = File(cacheDir, "$TARBALL.sig")
        val conn = (URL("$ROOTFS_URL.sig").openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
        }
        try {
            check(conn.responseCode in 200..299) { "Signature: HTTP ${conn.responseCode}" }
            conn.inputStream.use { input -> sig.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        val total = tarball.length().coerceAtLeast(1)
        val error = Native.verifyImage(sig.path, tarball.path) { read, _ ->
            report(tr("Checking signature: {} / {} MB", read shr 20, total shr 20), read.toFloat() / total)
            !cancelled
        }
        sig.delete()
        // Abgebrochen ist nicht abgelehnt: das Archiv bleibt für den nächsten Versuch
        checkCancelled()
        if (error != null) {
            // Nicht wiederverwenden: beim nächsten Versuch frisch laden
            tarball.delete()
            error(tr("Image rejected: {}", error))
        }
    }

    private fun extract(tarball: File) {
        report("Unpacking", 0f)
        art.faeartz.kittylauncher.files.Trees.delete(proot.rootfs)
        val total = tarball.length().coerceAtLeast(1)
        val error = Native.extractRootfs(tarball.path, proot.rootfs.path) { read, entries ->
            report("Unpacking: $entries files", read.toFloat() / total)
            !cancelled
        }
        if (error != null) {
            art.faeartz.kittylauncher.files.Trees.delete(proot.rootfs)
            // Ein kaputtes Archiv nicht ewig wiederverwenden
            if (!cancelled) tarball.delete()
            error(tr("Unpacking: {}", error))
        }
    }

    private fun configure() {
        report(tr("Setting up"))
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

    private fun guest(step: String, script: String, timeoutMin: Long = GUEST_TIMEOUT_MIN, input: String? = null) {
        checkCancelled()
        report(step)
        // Mehrzeilige Skripte nur mit der ersten Zeile ins Log
        addLog("$ " + script.lineSequence().first() + if (script.contains('\n')) " …" else "")
        val process = proot.process(script).start()
        // Passwort o. Ä. über stdin, nie in der Befehlszeile oder im Log
        runCatching { process.outputStream.use { out -> if (input != null) out.write(input.toByteArray()) } }
        val reader = Thread {
            runCatching { process.inputStream.bufferedReader().forEachLine { addLog(it); report(step) } }
        }.apply { isDaemon = true; start() }
        // In kleinen Schritten warten, damit "abbrechen" auch hier wirkt
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(timeoutMin)
        while (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
            if (cancelled) {
                process.destroyForcibly()
                checkCancelled()
            }
            if (System.nanoTime() > deadline) {
                process.destroyForcibly()
                error(tr("{} is stuck (more than {} min)", step, timeoutMin))
            }
        }
        reader.join(1_000)
        check(process.exitValue() == 0) { tr("{} failed (exit {})", step, process.exitValue()) }
    }

    companion object {
        const val ROOTFS_URL = "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"
        private const val TARBALL = "ArchLinuxARM-aarch64-latest.tar.gz"
        /** ~830 MB Archiv + ~800 MB entpackt + Luft für pacman. */
        private const val NEEDED_BYTES = 3L shl 30
        private const val GUEST_TIMEOUT_MIN = 10L
        /** Liegt im Rootfs, sobald das Image vollständig entpackt ist. */
        const val EXTRACTED_MARKER = "var/lib/kittylauncher/extracted"
        /**
         * Nur entfernen, was da ist (ein zweiter Versuch findet nichts mehr). diffutils hängt sonst nur an
         * mkinitcpio und ginge mit, `diff` braucht man aber.
         */
        const val TRIM_SCRIPT = "pkgs=\$(pacman -Qq linux-aarch64 linux-firmware mkinitcpio 2>/dev/null); " +
            "if [ -n \"\$pkgs\" ]; then pacman -D --asexplicit diffutils >/dev/null 2>&1; pacman -Rns --noconfirm \$pkgs || exit 1; fi; " +
            "rm -rf /boot/* /var/cache/pacman/pkg/*"
    }
}
