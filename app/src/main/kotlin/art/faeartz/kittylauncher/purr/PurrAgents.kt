package art.faeartz.kittylauncher.purr

import art.faeartz.kittylauncher.linux.Proot
import java.io.File

/**
 * Sagt den Agents (Claude Code, opencode, Codex) Bescheid, dass es `purr` gibt: ein verwalteter Block in
 * ihren globalen Anleitungsdateien, für root und den eigenen Benutzer. Was sonst in den Dateien steht, bleibt.
 */
object PurrAgents {
    fun write(proot: Proot) {
        if (!proot.installed) return
        val homes = listOfNotNull(File(proot.rootfs, "root"), proot.user?.let { File(proot.rootfs, "home/$it") })
        for (home in homes) if (home.isDirectory) writeHome(home)
    }

    fun writeHome(home: File) {
        for (rel in Purr.AGENT_FILES) {
            val f = File(home, rel)
            val old = if (f.isFile) f.readText() else null
            val new = Purr.mergeBlock(old)
            if (new != old) {
                f.parentFile?.mkdirs()
                f.writeText(new)
            }
        }
    }
}
