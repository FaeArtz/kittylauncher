package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.linux.GuestFs
import art.faeartz.kittylauncher.linux.Proot
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

/** Datei oder Ordner in der Dateien-Ansicht, egal ob Linux, /sdcard oder freigegebener Ordner. */
interface Node {
    val name: String
    val dir: Boolean
    val size: Long
    val modified: Long
    /** Eindeutig, bei Ordnern Präfix ihrer Inhalte (dafür, dass man keinen Ordner in sich selbst kopiert). */
    val id: String
    /** Symlink: wird angezeigt und lässt sich öffnen, Löschen und Umbenennen treffen nur den Link. */
    val link: Boolean get() = false

    fun children(): List<Node>
    fun input(): InputStream
    /** Neue Datei in diesem Ordner; der Name ist vorher mit [FileOps.freeName] geprüft. */
    fun create(name: String): Pair<Node, OutputStream>
    fun mkdir(name: String): Node
    fun delete()
    fun rename(newName: String)
}

/** Datei auf dem Android-Dateisystem. [rootfs]: gesetzt für Linux, damit absolute Links richtig aufgelöst werden. */
class LocalNode(val file: File, private val rootfs: File? = null) : Node {
    override val name: String get() = file.name
    override val link = Files.isSymbolicLink(file.toPath())

    /** Wohin es wirklich geht: Links im Linux meinen Gast-Pfade, /sdcard den Handy-Speicher. */
    val target: File = if (!link) file else resolveLink()

    override val dir = target.isDirectory
    override val size = if (dir) 0 else target.length()
    override val modified = target.lastModified()
    override val id: String get() = runCatching { target.canonicalPath }.getOrDefault(target.path)

    private fun resolveLink(): File {
        val raw = Files.readSymbolicLink(file.toPath()).toString()
        if (raw == "/sdcard" || raw.startsWith("/sdcard/")) return File(Proot.SDCARD + raw.removePrefix("/sdcard"))
        if (rootfs == null) return file
        return GuestFs.resolve(rootfs, "/" + file.relativeTo(rootfs).path) ?: file
    }

    override fun children(): List<Node> =
        (target.listFiles() ?: throw IOException(tr("folder not readable"))).map { LocalNode(it, rootfs?.takeIf { r -> target.startsWith(r) }) }

    override fun input(): InputStream = target.inputStream()

    override fun create(name: String): Pair<Node, OutputStream> {
        val f = File(target, name)
        if (!f.createNewFile()) throw IOException(tr("already exists: {}", name))
        return LocalNode(f, rootfs) to f.outputStream()
    }

    override fun mkdir(name: String): Node {
        val f = File(target, name)
        if (!f.mkdir()) throw IOException(tr("can't create folder: {}", name))
        return LocalNode(f, rootfs)
    }

    override fun delete() { if (!Trees.delete(file)) throw IOException("can't delete: $name") }

    override fun rename(newName: String) {
        val to = File(file.parentFile, newName)
        if (Files.exists(to.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw IOException(tr("already exists: {}", newName))
        if (!file.renameTo(to)) throw IOException("can't rename: $name")
    }
}

object FileOps {
    /** null = in Ordnung, sonst was nicht stimmt. */
    fun nameProblem(name: String): String? = when {
        name.isBlank() -> tr("name is missing")
        name == "." || name == ".." || '/' in name || '\u0000' in name -> tr("can't be used as a name")
        name.toByteArray().size > 255 -> tr("name is too long")
        else -> null
    }

    /** "a.txt" → "a (2).txt", solange es den Namen in [taken] gibt. Handy-Speicher unterscheidet Groß/klein nicht. */
    fun freeName(name: String, taken: Collection<String>): String {
        val low = taken.map { it.lowercase() }.toSet()
        if (name.lowercase() !in low) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var i = 2
        while (true) {
            val n = name.substring(0, dot) + " ($i)" + name.substring(dot)
            if (n.lowercase() !in low) return n
            i++
        }
    }

    /** Ergebnis: kopierte Dateien und ausgelassene Links (die zeigen woanders hin und gehen nicht mit). */
    data class Copied(val files: Int, val skipped: Int) { operator fun plus(o: Copied) = Copied(files + o.files, skipped + o.skipped) }

    /** Kopiert [src] in den Ordner [into]. Überschreibt nie, sondern nimmt einen freien Namen. */
    fun copy(src: Node, into: Node, onFile: (String) -> Unit = {}): Copied {
        if (src.dir && (into.id == src.id || into.id.startsWith(src.id.trimEnd('/') + "/"))) throw IOException(tr("a folder can't go into itself"))
        return copyTo(src, into, freeName(src.name, into.children().map { it.name }), onFile)
    }

    private fun copyTo(src: Node, into: Node, name: String, onFile: (String) -> Unit): Copied {
        if (src.link) return Copied(0, 1)
        if (src.dir) {
            // Inhalt vor dem Anlegen lesen: ein unlesbarer Ordner soll keine leere Kopie hinterlassen
            val inside = src.children()
            val d = into.mkdir(name)
            return inside.fold(Copied(0, 0)) { n, c -> n + copyTo(c, d, c.name, onFile) }
        }
        onFile(src.name)
        val input = src.input()
        input.use { i ->
            val (node, out) = into.create(name)
            try { out.use { i.copyTo(it) } } catch (e: Exception) { runCatching { node.delete() }; throw e }
        }
        return Copied(1, 0)
    }

    /** Verschiebt; gelöscht wird das Original erst, wenn wirklich alles kopiert ist. */
    fun move(src: Node, into: Node, onFile: (String) -> Unit = {}): Copied {
        if (src is LocalNode && into is LocalNode) {
            if (src.dir && !src.link && (into.id == src.id || into.id.startsWith(src.id.trimEnd('/') + "/"))) throw IOException(tr("a folder can't go into itself"))
            if (src.file.parentFile?.canonicalPath == into.id) return Copied(0, 0)
            val to = File(into.target, freeName(src.name, into.children().map { it.name }))
            if (src.file.renameTo(to)) return Copied(1, 0)
        }
        val r = copy(src, into, onFile)
        if (r.skipped > 0) throw IOException(tr("{}: {} link(s) can't be moved, the original stays", src.name, r.skipped))
        src.delete()
        return r
    }
}
