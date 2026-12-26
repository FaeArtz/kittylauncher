package art.faeartz.kittylauncher.files

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDateTime

class FileNamesTest {
    @Test fun fremdeNamen() {
        assertEquals("a.jpg", FileNames.clean("../../a.jpg"))
        assertEquals("datei", FileNames.clean(".."))
        assertEquals("datei", FileNames.clean(null))
        assertEquals("x_y", FileNames.clean("x\u0000y"))
    }

    @Test fun keineUeberschreibung() {
        val d = Files.createTempDirectory("dl").toFile()
        try {
            assertEquals("bild.jpg", FileNames.unique(d, "bild.jpg").name)
            java.io.File(d, "bild.jpg").writeText("1")
            assertEquals("bild (2).jpg", FileNames.unique(d, "bild.jpg").name)
            java.io.File(d, "bild (2).jpg").writeText("2")
            assertEquals("bild (3).jpg", FileNames.unique(d, "bild.jpg").name)
            java.io.File(d, "README").writeText("x")
            assertEquals("README (2)", FileNames.unique(d, "README").name)
            java.io.File(d, ".bashrc").writeText("x")
            assertEquals(".bashrc (2)", FileNames.unique(d, ".bashrc").name)
        } finally { d.deleteRecursively() }
    }

    @Test fun textName() {
        assertEquals("shared-20261226-041205.txt", FileNames.sharedText(LocalDateTime.of(2026, 12, 26, 4, 12, 5)))
    }
}
