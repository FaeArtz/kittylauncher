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
) {
    val rootfs = File(filesDir, "arch")
    val tmpDir = File(filesDir, "tmp")
    /** Leeres /sys-Gerüst: Android verbietet Apps fast ganz /sys, Tools wie btop wollen es durchlaufen. */
    val sysDir = File(filesDir, "sys")
    /** Ziel der Hardlink-Ersatzdateien (--link2symlink, Patch 0004), im Rootfs, geht mit ihm weg. */
    val linkStore = File(rootfs, "var/lib/proot/l2s")

    val installed: Boolean get() = File(rootfs, INSTALLED_MARKER).isFile

    /** Verzeichnisse anlegen, die proot binden soll: fehlt der Host-Ordner, überspringt proot den Bind still. */
    fun prepare() {
        tmpDir.mkdirs()
        for (sub in listOf("devices/system/cpu", "class", "block", "bus", "dev", "fs", "kernel")) File(sysDir, sub).mkdirs()
        if (rootfs.isDirectory) linkStore.mkdirs()
        File(rootfs, "var/lib/pacman/db.lck").delete()
    }

    fun argv(command: List<String>, killOnExit: Boolean = true): List<String> =
        listOf(File(nativeDir, "libproot.so").path) +
            (if (killOnExit) listOf("--kill-on-exit") else emptyList()) +
            listOf(
                "--link2symlink", "-0",
                "-r", rootfs.path,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "${sysDir.path}:/sys",
                "-b", "/sys/devices/system/cpu",
                "-b", "${tmpDir.path}:/tmp",
                "-b", "${tmpDir.path}:/dev/shm",
                "-w", GUEST_HOME,
                "/usr/bin/env", "-i",
            ) + guestEnv() + command

    /** Umgebung im Gast (nach env -i). */
    fun guestEnv(): List<String> = listOf(
        "HOME=$GUEST_HOME",
        "USER=root",
        "LANG=C.UTF-8",
        "TZ=$timeZone",
        "TERM=xterm-256color",
        "COLORTERM=truecolor",
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin:$GUEST_HOME/.local/bin",
    )

    /** Umgebung für proot selbst (Host-Seite). */
    fun hostEnv(): Map<String, String> = buildMap {
        put("PROOT_LOADER", File(nativeDir, "libproot-loader.so").path)
        put("PROOT_TMP_DIR", tmpDir.path)
        put("LD_LIBRARY_PATH", nativeDir.path)
        // Echter Pfad: proot vergleicht mit aufgelösten Pfaden, /data/user/0 ist ein Symlink.
        put("PROOT_L2S_DIR", runCatching { linkStore.canonicalPath }.getOrDefault(linkStore.path))
    }

    /** Ein `sh -c` im Gast ohne Terminal, stderr in stdout. */
    fun process(script: String): ProcessBuilder =
        ProcessBuilder(argv(listOf("/bin/sh", "-c", script))).apply {
            environment().clear()
            environment().putAll(hostEnv())
            redirectErrorStream(true)
        }

    /** Login-Shell für das Terminal. */
    fun shellArgv(): List<String> = argv(listOf("/bin/bash", "-l"))

    companion object {
        const val GUEST_HOME = "/root"
        const val INSTALLED_MARKER = "var/lib/kittylauncher/installed"
    }
}
