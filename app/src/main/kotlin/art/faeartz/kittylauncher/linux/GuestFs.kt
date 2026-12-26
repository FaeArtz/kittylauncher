package art.faeartz.kittylauncher.linux

import java.io.File
import java.nio.file.Files

/**
 * Liest Gast-Pfade von Android aus. Symlinks im Rootfs sind oft absolut (/usr/share/… → meint das
 * Rootfs, nicht Android), darum werden sie hier selbst aufgelöst, nie über das Android-Dateisystem.
 */
object GuestFs {
    private const val MAX_LINKS = 40

    /** Gast-Pfad → Datei im Rootfs, Links aufgelöst; null bei Schleife oder Ausbruch. */
    fun resolve(rootfs: File, guestPath: String): File? {
        // proot --link2symlink legt Hardlinks als Symlinks mit absolutem HOST-Pfad an (PROOT_L2S_DIR,
        // kanonisch: /data/data/… statt /data/user/0/…). Diesen Teil abschneiden, Rest ist ein Gast-Pfad.
        val hostPrefixes = listOfNotNull(rootfs.absolutePath, runCatching { rootfs.canonicalPath }.getOrNull())
            .distinct().map { it.trimEnd('/') + "/" }
        var parts = ArrayDeque(split(guestPath))
        val done = ArrayList<String>()
        var hops = 0
        while (parts.isNotEmpty()) {
            val part = parts.removeFirst()
            when (part) {
                "", "." -> continue
                ".." -> { if (done.isNotEmpty()) done.removeAt(done.lastIndex); continue }
            }
            done += part
            val host = File(rootfs, done.joinToString("/"))
            if (Files.isSymbolicLink(host.toPath())) {
                if (++hops > MAX_LINKS) return null
                val raw = Files.readSymbolicLink(host.toPath()).toString()
                val target = hostPrefixes.firstOrNull { raw.startsWith(it) }?.let { "/" + raw.removePrefix(it) } ?: raw
                done.removeAt(done.lastIndex)
                if (target.startsWith("/")) done.clear()
                parts = ArrayDeque(split(target) + parts)
            }
        }
        return File(rootfs, done.joinToString("/"))
    }

    private fun split(p: String) = p.split('/').filter { it.isNotEmpty() }
}

/** Sucht ein App-Icon wie ein Icon-Theme, nur hicolor und pixmaps (die hat jede App). */
object LinuxIcons {
    private val sizes = listOf("scalable", "512x512", "256x256", "192x192", "128x128", "96x96", "72x72", "64x64", "48x48", "32x32")

    fun candidates(name: String): List<String> {
        if (name.startsWith("/")) return listOf(name)
        val base = name.removeSuffix(".png").removeSuffix(".svg")
        return sizes.flatMap { s ->
            listOf("png", "svg").map { "/usr/share/icons/hicolor/$s/apps/$base.$it" }
        }.filter { !(it.contains("/scalable/") && it.endsWith(".png")) } +
            listOf("/usr/share/pixmaps/$base.png", "/usr/share/pixmaps/$base.svg", "/usr/share/pixmaps/$base.xpm")
    }

    fun find(rootfs: File, name: String): File? =
        candidates(name).asSequence().mapNotNull { GuestFs.resolve(rootfs, it) }.firstOrNull { it.isFile && !it.name.endsWith(".xpm") }
}
