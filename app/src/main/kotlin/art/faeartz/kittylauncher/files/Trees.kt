package art.faeartz.kittylauncher.files

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

object Trees {
    /**
     * Löscht [f] samt Inhalt, folgt aber nie einem Symlink. Kotlins deleteRecursively tut das: im Linux-Home
     * kann ~/handy auf /sdcard zeigen, dann wären die echten Handy-Dateien weg. Hier geht nur der Link.
     */
    fun delete(f: File): Boolean {
        val root = f.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return true
        return try {
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(p: Path, a: BasicFileAttributes): FileVisitResult { Files.delete(p); return FileVisitResult.CONTINUE }
                override fun postVisitDirectory(d: Path, e: IOException?): FileVisitResult {
                    if (e != null) throw e
                    Files.delete(d)
                    return FileVisitResult.CONTINUE
                }
            })
            true
        } catch (_: IOException) { false }
    }
}
