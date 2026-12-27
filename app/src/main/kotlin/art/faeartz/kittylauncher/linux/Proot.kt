package art.faeartz.kittylauncher.linux

import java.io.File

/**
 * Wie ein Gast-Prozess unter proot gestartet wird. Reine Daten, damit es ohne Gerät testbar ist.
 * Aufbau nach Omalauncher (linux/Proot.kt, MIT, Simon Schubert), auf das Nötigste gekürzt.
 */
class Proot(
    /** nativeLibraryDir: nur von dort darf die App Programme ausführen (API 29+). */
    val nativeDir: File,
    /** filesDir der App. */
    val filesDir: File,
    private val timeZone: String = java.util.TimeZone.getDefault().id,
    /** Hilfsskripte für /usr/local/bin im Gast (Name → Inhalt), bei jedem prepare() aktuell geschrieben. */
    private val guestScripts: () -> Map<String, String> = { emptyMap() },
    /** Am Ende von [prepare], z. B. die purr-Anleitung für Agents. */
    private val afterPrepare: (Proot) -> Unit = {},
    /** Linux-Fenster auf dem Grafikchip rechnen ([Gpu]). */
    private val gpu: () -> Boolean = { false },
    /** Aussehen der Linux-Fenster ([GuestLook]). */
    private val look: () -> GuestLook = { GuestLook.PLAIN },
) {
    val rootfs = File(filesDir, "arch")
    val tmpDir = File(filesDir, "tmp")
    /** Leeres /sys-Gerüst: Android verbietet Apps fast ganz /sys, Tools wie btop wollen es durchlaufen. */
    val sysDir = File(filesDir, "sys")
    /** Ersatz für /proc-Einträge, die Android sperrt ([FakeProc]). */
    val procDir = File(filesDir, "proc")

    private val cpus = Runtime.getRuntime().availableProcessors()

    /** Echte Werte für /proc/stat & Co. ([LiveProc]); start/stop macht LinuxService. */
    val liveProc by lazy { LiveProcWriter(procDir, sysDir, cpus, ::uptimeSec) }

    /** Temperaturen (btop, sensors-Widgets): echte Ordner, wenn Android sie lesen lässt. Die Einträge in
     *  /sys/class/thermal sind Links nach /sys/devices/virtual/thermal, darum beide. */
    private val thermalBinds: List<String> by lazy {
        val dirs = listOf("/sys/class/thermal", "/sys/devices/virtual/thermal")
        if (dirs.all { File(it).list()?.isNotEmpty() == true }) dirs.flatMap { listOf("-b", it) } else emptyList()
    }

    /** Gemeinsamer Speicher des Handys (Hauptbenutzer). */
    val sdcard = File(SDCARD)

    /** Seit Gerätestart; in Unit-Tests (ohne android.os) ein beliebiger Zähler. */
    private fun uptimeSec(): Double = runCatching { android.os.SystemClock.elapsedRealtime() / 1000.0 }
        .getOrElse { System.nanoTime() / 1e9 }

    /** Einmal pro Prozess geprüft: welche /proc-Dateien gesperrt sind, die bekommen den Ersatz. */
    private val procBinds: List<String> by lazy {
        FakeProc.files(1, 0.0, "").keys.filter { !FakeProc.readable("/proc/$it") }
            .flatMap { listOf("-b", "${File(procDir, it).path}:/proc/$it") } +
            // "!" = die Datei selbst überdecken, nicht das Ziel des Links (/proc/self/mounts)
            if (FakeProc.readable("/proc/diskstats")) emptyList() else listOf("-b", "${File(procDir, "mtab").path}:/etc/mtab!")
    }
    /** Ziel der Hardlink-Ersatzdateien (--link2symlink, Patch 0004), im Rootfs, geht mit ihm weg. */
    val linkStore = File(rootfs, "var/lib/proot/l2s")
    /** $XDG_RUNTIME_DIR im Gast; hier liegt der Wayland-Socket des Compositors. */
    val runtimeDir = File(filesDir, "xdg")
    val waylandSocket = File(runtimeDir, "wayland-0")

    /** Hier wartet der Ton-Server (kitty-sound), an der Stelle, wo PulseAudio seinen Socket hätte. */
    val soundSocket = File(runtimeDir, "pulse/native")

    val installed: Boolean get() = File(rootfs, INSTALLED_MARKER).isFile

    /** Eigener Benutzer aus dem Setup, null = root. Terminal, Apps und Widget-Befehle laufen dann als er. */
    val user: String? get() = File(rootfs, USER_FILE).takeIf { it.isFile }?.readText()?.trim()?.takeIf { SetupChoice.validName(it) }

    /** UID des Benutzers aus /etc/passwd im Gast, 0 für root. */
    val uid: Int get() {
        val u = user ?: return 0
        return runCatching {
            File(rootfs, "etc/passwd").readLines().firstNotNullOfOrNull { l ->
                l.split(":").takeIf { it.size > 2 && it[0] == u }?.get(2)?.toIntOrNull()
            }
        }.getOrNull() ?: 0
    }

    /** $XDG_RUNTIME_DIR im Gast: /run/user/<uid> wie im normalen Linux; GTK & Co. prüfen das. */
    val guestRuntimeDir: String get() = "/run/user/$uid"

    /** $HOME im Gast für den, der arbeitet. */
    val home: String get() = user?.let { "/home/$it" } ?: GUEST_HOME

    /**
     * [script] als eigener Benutzer, wenn es einen gibt: `su -l` (wie ein Login), die Wayland- und
     * Sprachvariablen bleiben stehen. Ohne Benutzer unverändert als root.
     */
    fun asUser(script: String): String {
        val u = user ?: return script
        // --session-command statt -c: -c startet eine neue Sitzung ohne Terminal, dann hat bash keine
        // Job-Control ("cannot set terminal process group", Strg+Z/fg gehen nicht). Am Flip5 geprüft.
        return "exec su -l -w $KEEP_ENV $u --session-command ${shellQuote(script)}"
    }

    /** Verzeichnisse anlegen, die proot binden soll: fehlt der Host-Ordner, überspringt proot den Bind still. */
    fun prepare() {
        tmpDir.mkdirs()
        for (sub in listOf("devices/system/cpu", "devices/virtual/thermal", "class/thermal", "block", "bus", "dev", "fs", "kernel")) File(sysDir, sub).mkdirs()
        runtimeDir.mkdirs()
        // Ersatz für gesperrte /proc-Dateien: Rahmen einmal anlegen, stat/uptime/loadavg/net/dev mit echten
        // Werten (LiveProc; läuft, solange LinuxService lebt, hier einmal für Terminal und Widgets)
        for ((name, text) in FakeProc.files(cpus, uptimeSec(), System.getProperty("os.version") ?: "6.1")) {
            val f = File(procDir, name)
            f.parentFile?.mkdirs()
            if (!f.isFile || (name !in LiveProc.FILES && f.readText() != text)) f.writeText(text)
        }
        if (!FakeProc.readable("/proc/diskstats")) runCatching {
            val f = File(rootfs, "etc/fstab")
            if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) DiskIo.fstab(f.readText())?.let(f::writeText)
        }
        // pacman kann beim Aktualisieren von "filesystem" seinen Link an diese Stelle legen
        File(procDir, "mtab").let { if (java.nio.file.Files.isSymbolicLink(it.toPath())) it.delete() }
        File(procDir, "mtab").let { if (!it.isFile || it.readText() != DiskIo.MTAB) it.writeText(DiskIo.MTAB) }
        if (procBinds.isNotEmpty()) liveProc.refresh(all = true)
        if (rootfs.isDirectory) {
            linkStore.mkdirs()
            // Mountpunkt, damit / ihn listet und proot nicht ins Rootfs schreibt
            File(rootfs, guestRuntimeDir.removePrefix("/")).mkdirs()
        }
        // Eine Sperre von einem abgebrochenen pacman räumen, aber nur einmal pro App-Start: danach kann sie
        // zu einem pacman gehören, das gerade in einem anderen Terminal läuft.
        if (staleLockCleared.compareAndSet(false, true)) {
            File(rootfs, "var/lib/pacman/db.lck").delete()
            clearLeftovers()
        }
        if (File(rootfs, "usr").isDirectory) {
            val bin = File(rootfs, "usr/local/bin").apply { mkdirs() }
            for ((name, text) in guestScripts()) {
                val f = File(bin, name)
                if (!f.isFile || f.readText() != text) f.writeText(text)
                f.setExecutable(true, false)
            }
            runCatching { afterPrepare(this) }
        }
    }

    /** Hilfsordner von proot, die liegen blieben, weil Android es beendet hat; im Gast stehen sie sonst in /tmp herum. */
    internal fun clearLeftovers(alive: (String) -> Boolean = { File("/proc/$it").exists() }) {
        for (dir in tmpDir.listFiles().orEmpty()) {
            val pid = LEFTOVER.matchEntire(dir.name)?.groupValues?.get(1) ?: continue
            if (!alive(pid)) runCatching { deleteTree(dir.toPath()) }
        }
    }

    /** Folgt keinen Links: /tmp gehört dem Gast, darin könnte einer sonst wohin zeigen. */
    private fun deleteTree(p: java.nio.file.Path) {
        if (java.nio.file.Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            java.nio.file.Files.newDirectoryStream(p).use { it.forEach(::deleteTree) }
        java.nio.file.Files.delete(p)
    }

    fun argv(command: List<String>, killOnExit: Boolean = true): List<String> =
        listOf(File(nativeDir, "libproot.so").path) +
            (if (killOnExit) listOf("--kill-on-exit") else emptyList()) +
            listOf(
                // Android hat kein System-V-IPC; ohne das scheitert fakeroot und damit makepkg (yay/paru)
                "--link2symlink", "--sysvipc", "-0",
                "-r", rootfs.path,
                "-b", "/dev",
                "-b", "/proc",
            ) + procBinds + listOf(
                "-b", "${sysDir.path}:/sys",
                "-b", "/sys/devices/system/cpu",
            ) + thermalBinds + listOf(
                "-b", "${tmpDir.path}:/tmp",
                "-b", "${tmpDir.path}:/dev/shm",
                "-b", "${runtimeDir.path}:$guestRuntimeDir",
                // Handy-Speicher: ohne Recht sieht Linux hier nur, was es selbst angelegt hat (Download, Documents,
                // Pictures …), mit "Zugriff auf alle Dateien" alles. /storage für Pfade, die Android-Apps nennen.
                "-b", "/storage",
                "-b", "$SDCARD:/sdcard",
                // Arbeitsordner = Home dessen, der arbeitet; sonst starten Widget-Befehle des Benutzers in /root
                "-w", home,
                "/usr/bin/env", "-i",
            ) + guestEnv() + command

    /** Umgebung im Gast (nach env -i). */
    fun guestEnv(): List<String> = listOf(
        "HOME=$GUEST_HOME",
        // Ohne SHELL starten Terminals wie Konsole mit einer Warnung (su -l setzt es für Benutzer selbst)
        "SHELL=/bin/bash",
        "USER=root",
        "LANG=C.UTF-8",
        "TZ=$timeZone",
        "TERM=xterm-256color",
        "COLORTERM=truecolor",
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin:$GUEST_HOME/.local/bin",
        // Wayland: unser Compositor. Ohne [Gpu] rendert Mesa auf der CPU.
        "XDG_RUNTIME_DIR=$guestRuntimeDir",
        "WAYLAND_DISPLAY=${waylandSocket.name}",
        "XDG_SESSION_TYPE=wayland",
        "GDK_BACKEND=wayland",
        "QT_QPA_PLATFORM=wayland",
        "SDL_VIDEODRIVER=wayland",
        "MOZ_ENABLE_WAYLAND=1",
        "ELECTRON_OZONE_PLATFORM_HINT=wayland",
        "LIBGL_ALWAYS_SOFTWARE=1",
        // Ausdrücklich, sonst sucht libpulse nach einem eigenen Server und will einen starten
        "PULSE_SERVER=unix:$guestRuntimeDir/pulse/native",
        // Agents und Node-Tools wollen sich selbst aktualisieren; unter proot geht das schief, pacman/npm machen das
        "DISABLE_AUTOUPDATER=1",
        "OPENCODE_DISABLE_AUTOUPDATE=1",
    ) + ((if (gpu()) Gpu.ENV else emptyMap()) + look().env()).map { (k, v) -> "$k=$v" }

    /** Umgebung für proot selbst (Host-Seite). */
    fun hostEnv(): Map<String, String> = buildMap {
        put("PROOT_LOADER", File(nativeDir, "libproot-loader.so").path)
        put("PROOT_TMP_DIR", tmpDir.path)
        put("LD_LIBRARY_PATH", nativeDir.path)
        // Echter Pfad: proot vergleicht mit aufgelösten Pfaden, /data/user/0 ist ein Symlink.
        put("PROOT_L2S_DIR", runCatching { linkStore.canonicalPath }.getOrDefault(linkStore.path))
    }

    /**
     * Ein `sh -c` im Gast ohne Terminal, stderr in stdout. [keepChildren] für Apps: ihr Starter endet oft
     * gleich (z. B. ein Wrapper-Skript), das Programm soll trotzdem weiterlaufen.
     */
    fun process(script: String, keepChildren: Boolean = false): ProcessBuilder =
        ProcessBuilder(argv(listOf("/bin/sh", "-c", script), killOnExit = !keepChildren)).apply {
            environment().clear()
            environment().putAll(hostEnv())
            redirectErrorStream(true)
        }

    /** Ein Widget-Befehl: `bash -c` ohne Login, stdout und stderr getrennt (für `status`). Als eigener Benutzer, wenn es ihn gibt. */
    fun widgetProcess(script: String): ProcessBuilder =
        ProcessBuilder(argv(listOf("/bin/bash", "-c", user?.let { u -> "exec su -w $KEEP_ENV $u -c ${shellQuote(script)}" } ?: script), killOnExit = true)).apply {
            environment().clear()
            environment().putAll(hostEnv())
        }

    /**
     * Login-Shell für das Terminal; mit [command] erst der Befehl, danach bleibt die Shell offen.
     * [rootCommand] läuft vorher sichtbar als root (Pakete, Agent-Installation): so geht das auch für
     * einen Benutzer ohne sudo und ohne Passwortabfrage. Die App fragt vorher selbst nach.
     */
    fun shellArgv(command: String? = null, rootCommand: String? = null): List<String> {
        val inner = listOfNotNull(command, "exec /bin/bash -l").joinToString("; ")
        val shell = if (user != null) asUser(inner) else inner
        return argv(listOf("/bin/bash", "-lc", listOfNotNull(ON_SHELL_START, rootCommand, shell).joinToString("; ")))
    }

    private val staleLockCleared = java.util.concurrent.atomic.AtomicBoolean(false)

    companion object {
        /** Läuft vor jeder Terminal-Shell: einmalige Reparaturen für Installationen von früher. */
        const val ON_SHELL_START = "[ -x /usr/local/bin/kitty-mirrors ] && /usr/local/bin/kitty-mirrors --once"

        /** PROOT_TMP_DIR/proot-<pid>-XXXXXX */
        private val LEFTOVER = Regex("proot-(\\d+)-\\w{6}")

        const val GUEST_HOME = "/root"
        /** Gemeinsamer Speicher, wie Android ihn Apps zeigt. */
        const val SDCARD = "/storage/emulated/0"
        const val INSTALLED_MARKER = "var/lib/kittylauncher/installed"
        const val USER_FILE = "var/lib/kittylauncher/user"
        /** Bleibt bei `su -l` stehen: ohne sie finden Apps den Compositor nicht. */
        const val KEEP_ENV = "LANG,TZ,COLORTERM,XDG_RUNTIME_DIR,WAYLAND_DISPLAY,XDG_SESSION_TYPE,GDK_BACKEND,QT_QPA_PLATFORM," +
            "SDL_VIDEODRIVER,MOZ_ENABLE_WAYLAND,ELECTRON_OZONE_PLATFORM_HINT,LIBGL_ALWAYS_SOFTWARE,PULSE_SERVER,DISABLE_AUTOUPDATER,OPENCODE_DISABLE_AUTOUPDATE," +
            "VK_DRIVER_FILES,MESA_LOADER_DRIVER_OVERRIDE,MESA_VK_WSI_DEBUG,ADW_DEBUG_COLOR_SCHEME,QT_QPA_PLATFORMTHEME"

        fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
    }
}
