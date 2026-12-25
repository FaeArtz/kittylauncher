package art.faeartz.kittylauncher.linux

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuestFsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun link(root: File, at: String, to: String) {
        val f = File(root, at); f.parentFile.mkdirs()
        Files.createSymbolicLink(f.toPath(), File(to).toPath())
    }

    @Test fun absoluteLinksBleibenImRootfs() {
        val root = tmp.newFolder("arch")
        File(root, "usr/share/icons/hicolor/48x48/apps").mkdirs()
        File(root, "usr/share/icons/hicolor/48x48/apps/foot.png").writeText("png")
        link(root, "usr/share/pixmaps/foot.png", "/usr/share/icons/hicolor/48x48/apps/foot.png")
        assertEquals(File(root, "usr/share/icons/hicolor/48x48/apps/foot.png"), GuestFs.resolve(root, "/usr/share/pixmaps/foot.png"))
    }

    @Test fun relativeLinksUndPunktPunkt() {
        val root = tmp.newFolder("arch")
        File(root, "usr/lib").mkdirs()
        File(root, "usr/lib/x").writeText("x")
        link(root, "lib", "usr/lib")
        link(root, "usr/bin/y", "../lib/x")
        assertEquals("x", GuestFs.resolve(root, "/usr/bin/y")!!.readText())
        assertEquals("x", GuestFs.resolve(root, "/lib/x")!!.readText())
        // .. über / hinaus bleibt bei /
        assertEquals(File(root, "lib/x").canonicalFile, GuestFs.resolve(root, "/../../lib/x")!!.canonicalFile)
    }

    @Test fun schleifeIstNull() {
        val root = tmp.newFolder("arch")
        link(root, "a", "/b")
        link(root, "b", "/a")
        assertNull(GuestFs.resolve(root, "/a"))
    }

    @Test fun iconSucheGrößtesZuerst() {
        val root = tmp.newFolder("arch")
        for (s in listOf("48x48", "256x256")) {
            File(root, "usr/share/icons/hicolor/$s/apps").mkdirs()
            File(root, "usr/share/icons/hicolor/$s/apps/foot.png").writeText(s)
        }
        assertEquals("256x256", LinuxIcons.find(root, "foot")!!.readText())
        assertNull(LinuxIcons.find(root, "gibtsnicht"))
    }
}
