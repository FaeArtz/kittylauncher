package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.ui.tr
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object FileNames {
    /** Kein Pfad, nichts Verstecktes aus Versehen, nicht leer: Namen aus fremden Apps. */
    fun clean(name: String?): String {
        val n = name.orEmpty().substringAfterLast('/').replace('\u0000', '_').trim()
        return when {
            n.isEmpty() || n == "." || n == ".." -> "file"
            else -> n
        }
    }

    /** "bild.jpg" → "bild (2).jpg", wenn es "bild.jpg" in [dir] schon gibt. */
    fun unique(dir: File, name: String): File {
        val f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        var i = 2
        while (File(dir, "$base ($i)$ext").exists()) i++
        return File(dir, "$base ($i)$ext")
    }

    /**
     * Warum Android [name] nicht so speichert (es würde ihn still ändern), sonst null. [siblings]: was schon im
     * Ordner liegt; der Handy-Speicher unterscheidet Groß und Klein nicht.
     */
    fun androidProblem(name: String, siblings: Collection<String>): String? {
        if (name.any { it in "\"*:<>?\\|" || it < ' ' || it == '\u007f' }) return "android does not allow this character in names (\" * : < > ? \\ |)"
        val twin = siblings.firstOrNull { it != name && it.equals(name, ignoreCase = true) } ?: return null
        return tr("differs from {} only in upper/lower case, the phone can't store that", twin)
    }

    /** Geteilter Text oder Link wird zu shared-20261226-0412.txt. */
    fun sharedText(now: LocalDateTime = LocalDateTime.now()): String =
        "shared-" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt"
}
