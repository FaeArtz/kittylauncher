package art.faeartz.kittylauncher.files

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object FileNames {
    /** Kein Pfad, nichts Verstecktes aus Versehen, nicht leer: Namen aus fremden Apps. */
    fun clean(name: String?): String {
        val n = name.orEmpty().substringAfterLast('/').replace('\u0000', '_').trim()
        return when {
            n.isEmpty() || n == "." || n == ".." -> "datei"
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

    /** Geteilter Text oder Link wird zu shared-20261226-0412.txt. */
    fun sharedText(now: LocalDateTime = LocalDateTime.now()): String =
        "shared-" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt"
}
