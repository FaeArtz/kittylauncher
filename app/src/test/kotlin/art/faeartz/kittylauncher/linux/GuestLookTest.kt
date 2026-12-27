package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GuestLookTest {
    @get:Rule val tmp = TemporaryFolder()
    private val home = "/home/miau"
    private fun f(p: String) = File(tmp.root, p)

    @Test fun anlegenWechselnWegraeumen() {
        f("etc").mkdirs()
        GuestLook.THEME.apply(tmp.root, home, Themes.finnTerm)
        val css = f("home/miau/.config/gtk-3.0/gtk.css")
        assertTrue("#060409" in css.readText())
        assertTrue("--window-bg-color: #140e1e" in f("home/miau/.config/gtk-4.0/gtk.css").readText())
        GuestLook.THEME.apply(tmp.root, home, Themes.byId("nord")!!)
        assertTrue("#2e3440" in css.readText())
        GuestLook.DARK.apply(tmp.root, home, Themes.finnTerm)
        assertFalse(css.exists())
        assertTrue("prefer-dark" in f("etc/gtk-3.0/settings.ini").readText())
        GuestLook.PLAIN.apply(tmp.root, home, Themes.finnTerm)
        assertFalse(f("etc/gtk-3.0/settings.ini").exists())
        assertEquals(emptyMap<String, String>(), GuestLook.PLAIN.env())
    }

    @Test fun eigeneDateienBleiben() {
        f("etc").mkdirs()
        val own = f("home/miau/.config/gtk-3.0/gtk.css").apply { parentFile!!.mkdirs(); writeText("* { color: red; }") }
        val dots = f("dots").apply { mkdirs() }
        Files.createSymbolicLink(f("home/miau/.config/gtk-4.0").toPath(), dots.toPath())
        for (l in GuestLook.entries) l.apply(tmp.root, home, Themes.finnTerm)
        assertEquals("* { color: red; }", own.readText())
        assertEquals(0, dots.list()!!.size)
    }

    /** Schreibt die Dateien zum Ansehen am PC, wenn man danach fragt. */
    @Test fun zumAnsehen() {
        val out = System.getenv("KITTY_LOOK_OUT") ?: return
        GuestLook.THEME.apply(File(out), home, Themes.finnTerm)
    }
}
