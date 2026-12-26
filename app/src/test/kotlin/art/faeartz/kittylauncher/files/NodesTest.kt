package art.faeartz.kittylauncher.files

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class NodesTest {
    private val tmp = Files.createTempDirectory("nodes").toFile().canonicalFile
    private fun dir(p: String) = File(tmp, p).apply { mkdirs() }
    private fun file(p: String, t: String) = File(tmp, p).apply { parentFile!!.mkdirs(); writeText(t) }
    private fun link(p: String, to: File) = Files.createSymbolicLink(File(tmp, p).toPath(), to.toPath())

    @After fun weg() { Trees.delete(tmp) }

    /** ~/handy → /sdcard: Löschen im Linux darf nie im Handy-Speicher landen. */
    @Test fun loeschenFolgtKeinemLink() {
        file("handy/foto.jpg", "wichtig")
        file("home/a/x.txt", "x")
        link("home/a/handy", dir("handy"))
        LocalNode(File(tmp, "home/a")).delete()
        assertFalse(File(tmp, "home/a").exists())
        assertEquals("wichtig", File(tmp, "handy/foto.jpg").readText())
        // Auch direkt auf den Link
        link("home/direkt", dir("handy"))
        LocalNode(File(tmp, "home/direkt")).delete()
        assertFalse(Files.isSymbolicLink(File(tmp, "home/direkt").toPath()))
        assertTrue(File(tmp, "handy/foto.jpg").exists())
    }

    @Test fun kopierenUeberschreibtNie() {
        file("a/bild.jpg", "neu"); file("b/bild.jpg", "alt"); file("a/o/tief.txt", "t")
        val b = LocalNode(dir("b"))
        FileOps.copy(LocalNode(File(tmp, "a/bild.jpg")), b)
        FileOps.copy(LocalNode(File(tmp, "a/o")), b)
        assertEquals("alt", File(tmp, "b/bild.jpg").readText())
        assertEquals("neu", File(tmp, "b/bild (2).jpg").readText())
        assertEquals("t", File(tmp, "b/o/tief.txt").readText())
        assertEquals("c (2)", FileOps.freeName("c", listOf("C")))
    }

    @Test fun nichtInSichSelbst() {
        file("a/b/x", "x")
        val a = LocalNode(File(tmp, "a"))
        assertThrows(IOException::class.java) { FileOps.copy(a, LocalNode(File(tmp, "a/b"))) }
        assertThrows(IOException::class.java) { FileOps.move(a, LocalNode(File(tmp, "a/b"))) }
        // Nachbar mit gleichem Anfang ist kein Unterordner
        FileOps.copy(a, LocalNode(dir("ab")))
        assertEquals("x", File(tmp, "ab/a/b/x").readText())
    }

    @Test fun verschieben() {
        file("a/x.txt", "x"); file("b/x.txt", "schon da")
        FileOps.move(LocalNode(File(tmp, "a/x.txt")), LocalNode(File(tmp, "b")))
        assertFalse(File(tmp, "a/x.txt").exists())
        assertEquals("x", File(tmp, "b/x (2).txt").readText())
        // In denselben Ordner: nichts passiert
        FileOps.move(LocalNode(File(tmp, "b/x.txt")), LocalNode(File(tmp, "b")))
        assertEquals("schon da", File(tmp, "b/x.txt").readText())
    }

    @Test fun umbenennenUeberschreibtNicht() {
        file("a", "a"); file("b", "b")
        assertThrows(IOException::class.java) { LocalNode(File(tmp, "a")).rename("b") }
        LocalNode(File(tmp, "a")).rename("c")
        assertEquals("a", File(tmp, "c").readText()); assertEquals("b", File(tmp, "b").readText())
    }

    @Test fun linuxLinksMeinenLinux() {
        file("arch/usr/share/x.txt", "gast"); dir("arch/root")
        Files.createSymbolicLink(File(tmp, "arch/root/l").toPath(), java.nio.file.Paths.get("/usr/share"))
        Files.createSymbolicLink(File(tmp, "arch/root/handy").toPath(), java.nio.file.Paths.get("/sdcard"))
        val r = File(tmp, "arch")
        val l = LocalNode(File(r, "root/l"), r)
        assertTrue(l.link && l.dir)
        assertEquals(listOf("x.txt"), l.children().map { it.name })
        assertEquals("/storage/emulated/0", LocalNode(File(r, "root/handy"), r).target.path)
    }

    @Test fun namen() {
        assertNull(FileOps.nameProblem("notiz.txt"))
        for (n in listOf("", " ", "..", "a/b")) assertTrue(n, FileOps.nameProblem(n) != null)
    }
}
