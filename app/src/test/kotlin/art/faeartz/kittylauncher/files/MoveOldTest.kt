package art.faeartz.kittylauncher.files

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/** ~/handy heißt seit 0.1.0-beta.2 ~/phone. */
class MoveOldTest {
    private val home = Files.createTempDirectory("home").toFile()
    private val old = File(home, "handy")
    private val new = File(home, "phone")
    @After fun weg() { home.deleteRecursively() }

    @Test fun kopieZiehtUmUndBehaeltZeiten() {
        File(old, "DCIM").mkdirs()
        val f = File(old, "DCIM/a.jpg").apply { writeText("miau"); setLastModified(1_700_000_000_000) }
        HandyFiles.moveOld(home, true)
        assertFalse(f.exists())
        assertEquals("miau", File(new, "DCIM/a.jpg").readText())
        assertEquals(1_700_000_000_000, File(new, "DCIM/a.jpg").lastModified())
    }

    @Test fun nichtsWirdUeberschrieben() {
        File(old, "x").mkdirs(); new.mkdirs()
        HandyFiles.moveOld(home, true)
        assertTrue(File(old, "x").isDirectory)
    }

    @Test fun nurUnserLinkVerschwindet() {
        Files.createSymbolicLink(old.toPath(), Paths.get("/sdcard"))
        HandyFiles.moveOld(home, false)
        assertFalse(Files.isSymbolicLink(old.toPath()))
        Files.createSymbolicLink(old.toPath(), Paths.get("/mnt/woanders"))
        HandyFiles.moveOld(home, true)
        assertTrue(Files.isSymbolicLink(old.toPath()))
    }

    @Test fun ausgeschaltetBleibtDieKopieLiegen() {
        old.mkdirs()
        HandyFiles.moveOld(home, false)
        assertTrue(old.isDirectory)
    }
}
