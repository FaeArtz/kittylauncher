package art.faeartz.kittylauncher.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppFilterTest {
    private fun filter(vararg tags: Pair<String, Map<String, String>>) = AppFilter().apply { for ((n, a) in tags) tag(n) { a[it] } }
    private fun item(c: String, d: String) = "item" to mapOf("component" to c, "drawable" to d)

    @Test fun `findet die genaue Aktivitaet vor der App`() {
        val f = filter(item("ComponentInfo{org.a/org.a.Main}", "a"), item("ComponentInfo{org.a/org.a.Second}", "a_two"))
        assertEquals("a_two", f.of("org.a", "org.a.Second", 1).first())
        assertEquals(listOf("a"), f.of("org.a", "org.a.Unknown", 1))
        assertEquals(emptyList<String>(), f.of("org.b", "x", 1))
        assertTrue(f.covers("org.a")); assertFalse(f.covers("org.b"))
    }

    @Test fun `versteht kurze Klassennamen und ueberspringt Unfug`() {
        assertEquals("org.a/org.a.Main", AppFilter.component("ComponentInfo{org.a/.Main}"))
        assertNull(AppFilter.component(":BROWSER"))
        assertNull(AppFilter.component("ComponentInfo{org.a}"))
        val f = filter(item("ComponentInfo{org.a/}", "a"), item("ComponentInfo{org.a/x}", " "), "item" to emptyMap(), "unbekannt" to emptyMap())
        assertEquals(0, f.size)
    }

    @Test fun `Kalender zeigt den Tag und hat das feste Bild als Ersatz`() {
        val f = filter(item("ComponentInfo{org.cal/org.cal.M}", "cal"), "calendar" to mapOf("component" to "ComponentInfo{org.cal/org.cal.M}", "prefix" to "cal_"))
        assertEquals(listOf("cal_26", "cal", "cal"), f.of("org.cal", "org.cal.M", 26))
        assertTrue(f.dated)
    }

    @Test fun `Linux-Apps nach Namen`() {
        val f = filter(item("ComponentInfo{org.mozilla.firefox/x.Y}", "firefox"), item("ComponentInfo{c/c.C}", "calculator_1"), item("ComponentInfo{d/d.D}", "calculator"))
        assertEquals("firefox", f.named("firefox", null))
        assertEquals("calculator", f.named(null, "org.gnome.Calculator"))
        assertEquals("firefox", f.named("/usr/share/pixmaps/firefox.png"))
        assertNull(f.named("gimp", "", "x"))
    }

    @Test fun `Kleid fuer unbekannte Apps`() {
        val f = filter("iconback" to mapOf("img1" to "b1", "img2" to "b2"), "iconmask" to mapOf("img1" to "m"), "iconupon" to mapOf("img" to "o"), "scale" to mapOf("factor" to "0.7"))
        assertEquals(listOf("b1", "b2"), f.backs); assertEquals(listOf("m"), f.masks); assertEquals(listOf("o"), f.overs)
        assertEquals(0.7f, f.scale)
        assertEquals(1f, filter("scale" to mapOf("factor" to "-3")).scale)
    }
}
