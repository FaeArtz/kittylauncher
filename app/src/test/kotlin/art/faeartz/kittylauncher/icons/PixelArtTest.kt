package art.faeartz.kittylauncher.icons

import art.faeartz.kittylauncher.apps.Group
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelArtTest {
    private val text = File("src/main/assets/pixel-icons.txt").readText()
    private val icons = PixelArt.parse(text)
    private fun solid(color: Int, n: Int = 144) = IntArray(n * n) { color }

    @Test fun `jedes Symbol in der Datei ist heil`() {
        val names = text.lines().filter { l -> l.isNotBlank() && l.any { it != '#' && it != '.' } }
        assertEquals(names, icons.keys.toList())
        assertEquals("doppelter Name", names.size, names.toSet().size)
    }

    @Test fun `ein kaputter Eintrag kostet nur sich selbst`() {
        val row = "#".repeat(12) + "\n"
        val some = PixelArt.parse("bad\n" + row.repeat(3) + "good\n" + row.repeat(12))
        assertEquals(setOf("good"), some.keys)
    }

    @Test fun `jede Gruppe und jede bekannte App hat ein Symbol, das es gibt`() {
        for (g in Group.entries) assertTrue(g.name, PixelApps.group(g) in icons)
        for (pkg in listOf("com.android.settings", "com.android.vending", "com.termux")) assertTrue(pkg, PixelApps.android(pkg) in icons)
        for (word in listOf("org.gnome.Calculator", "firefox-browser", "org.kde.dolphin", "/usr/share/icons/camera.png")) assertTrue(word, PixelApps.named(word) in icons)
        assertNull(PixelApps.android("com.whatsapp")); assertNull(PixelApps.named("blender"))
    }

    @Test fun `Telefon und Kontakte sind bei Huawei dieselbe App`() {
        assertEquals("phone", PixelApps.android("com.huawei.contacts", "com.android.contacts.activities.DialtactsActivity"))
        assertEquals("contacts", PixelApps.android("com.huawei.contacts", "com.android.contacts.activities.PeopleActivity"))
    }

    @Test fun `jedes Symbol ist in jedem Stil zu sehen und die Stile unterscheiden sich`() {
        for ((name, g) in icons) {
            val all = PixelStyle.entries.map { PixelArt.draw(g, it) }
            for (p in all) assertTrue(name, p.px.count { it != 0 } >= g.count { it })
            assertEquals(name, 3, all.map { it.px.toList() }.toSet().size)
        }
    }

    @Test fun `die Ohren zeigen die Art der App`() {
        val g = icons.getValue("kitty")
        assertTrue(PixelArt.draw(g, PixelStyle.CAT, Group.Games)[2, 1] != PixelArt.draw(g, PixelStyle.CAT, Group.Money)[2, 1])
    }

    @Test fun `verkleinern nimmt die haeufigste Farbe und laesst Durchsichtiges frei`() {
        val red = 0xffff0000.toInt()
        assertArrayEquals(IntArray(144) { red }, PixelArt.shrink(solid(red), 144, 144))
        assertArrayEquals(IntArray(144), PixelArt.shrink(solid(0), 144, 144))
        // Eine Zelle ist 12 breit: 8 rote und 4 blaue Spalten bleiben rot, statt lila zu werden
        val mixed = IntArray(144 * 144) { if (it % 12 < 8) red else 0xff0000ff.toInt() }
        assertEquals(red, PixelArt.shrink(mixed, 144, 144)[0])
    }

    @Test fun `unkenntliche Zeichen werden abgelehnt`() {
        assertNull("volle Flaeche", PixelArt.glyphOf(solid(0xffffffff.toInt()), 144, 144))
        assertNull("leer", PixelArt.glyphOf(solid(0), 144, 144))
        val half = IntArray(144 * 144) { if (it / 144 < 72) 0xffffffff.toInt() else 0 }
        assertEquals(72, assertNotNull(PixelArt.glyphOf(half, 144, 144)).let { PixelArt.glyphOf(half, 144, 144)!!.count { on -> on } })
    }

    /** Zum Anschauen: `PIXEL_GALLERY=/pfad/bild.ppm ./gradlew testDebugUnitTest --tests '*PixelArtTest*'`. */
    @Test fun `Galerie auf Wunsch`() {
        val to = System.getenv("PIXEL_GALLERY") ?: return
        val c = 5; val cell = 20 * c; val w = icons.size * cell; val h = 3 * cell
        val out = ByteArray(w * h * 3) { i -> byteArrayOf(0x17, 0x14, 0x1f)[i % 3] }
        icons.entries.forEachIndexed { k, (name, g) ->
            PixelStyle.entries.forEachIndexed { r, style ->
                val p = PixelArt.draw(g, style, Group.entries.firstOrNull { PixelApps.group(it) == name } ?: Group.Other)
                val s = 18 * c / p.size
                for (y in 0 until p.size * s) for (x in 0 until p.size * s) p[x / s, y / s].let { v ->
                    if (v != 0) for (b in 0..2) out[((r * cell + c + y) * w + k * cell + c + x) * 3 + b] = (v shr 16 - 8 * b).toByte()
                }
            }
        }
        File(to).writeBytes("P6 $w $h 255\n".toByteArray() + out)
    }
}
