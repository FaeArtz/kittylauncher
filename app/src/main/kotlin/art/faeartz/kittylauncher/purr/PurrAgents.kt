package art.faeartz.kittylauncher.purr

import art.faeartz.kittylauncher.linux.GuestFs
import art.faeartz.kittylauncher.linux.Proot
import java.io.File

/**
 * Sagt den Agents (Claude Code, opencode, Codex) Bescheid, dass es `purr` gibt: ein verwalteter Block in
 * ihren globalen Anleitungsdateien, für root und den eigenen Benutzer. Was sonst in den Dateien steht, bleibt.
 */
object PurrAgents {
    fun write(proot: Proot) {
        if (!proot.installed) return
        for (home in listOfNotNull("/root", proot.user?.let { "/home/$it" })) if (File(proot.rootfs, home).isDirectory) writeHome(proot.rootfs, home)
    }

    /** Die Dateien können Links sein (Dotfiles-Repo), auch absolute: die meinen Linux, nicht Android. */
    fun writeHome(rootfs: File, home: String) {
        for (rel in Purr.AGENT_FILES) runCatching {
            val f = GuestFs.resolve(rootfs, "$home/$rel") ?: return@runCatching
            // Dort hängt im laufenden Linux der Handy-Speicher; im Rootfs läge die Datei unsichtbar darunter
            if (f.startsWith(File(rootfs, "sdcard"))) return@runCatching
            val old = if (f.isFile) f.readText() else null
            val new = Purr.mergeBlock(old)
            if (new != old) {
                f.parentFile?.mkdirs()
                f.writeText(new)
            }
        }.onFailure { android.util.Log.w("purr", "anleitung für agents: $home/$rel", it) }
    }
}
