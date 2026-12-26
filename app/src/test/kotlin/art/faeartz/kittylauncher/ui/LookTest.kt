package art.faeartz.kittylauncher.ui

import art.faeartz.kittylauncher.apps.MonoIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    @Test fun `jedes tier passt ins raster und hat augen`() {
        for (p in Pet.entries) for (rows in p.frames) {
            assertTrue(p.id, rows.size <= Pet.HEIGHT)
            rows.forEach { assertEquals("${p.id}: $it", p.frames[0][0].length, it.length) }
            assertTrue(p.id, rows[0].length <= Pet.WIDTH)
            assertTrue(p.id, rows.sumOf { r -> r.count { it == 'e' } } >= 2)
            assertTrue(p.id, rows.all { r -> r.all { it in "#xo+e." } })
        }
    }

    @Test fun `unbekanntes faellt auf den standard zurueck`() {
        assertEquals(Look.CLASSIC, Look.byId(null)); assertEquals(Look.CLASSIC, Look.byId("weg")); assertEquals(Pet.CAT, Pet.byId("weg"))
    }

    @Test fun `grosse bilder werden verkleinert, aber nie unter 1080`() {
        assertEquals(1, Backdrop.sample(1080, 2400)); assertEquals(2, Backdrop.sample(3000, 4000)); assertEquals(1, Backdrop.sample(300, 200))
        assertTrue(minOf(9000, 12000) / Backdrop.sample(9000, 12000) >= 1080)
    }

    @Test fun `helle bilder werden staerker abgedunkelt`() {
        fun of(c: Int) = Backdrop.dimBy(IntArray(9) { c })
        assertEquals(0.25f, of(0x101010), 0.01f); assertEquals(0.8f, of(0xffffff), 0.01f); assertTrue(of(0x808080) in 0.5f..0.7f)
    }

    @Test fun `verwischen laesst einfarbiges in ruhe`() {
        val c = 0xff102030.toInt()
        assertTrue(Backdrop.blur(IntArray(20) { c }, 5, 4).all { it == c })
    }

    @Test fun `pixelstadt ist deckend und in jeder groesse moeglich`() {
        for ((w, h) in listOf(64 to 142, 64 to 64, 64 to 20)) assertTrue(Backdrop.cityPixels(Themes.finnTerm, w, h).let { p -> p.size == w * h && p.all { it ushr 24 == 255 } })
    }

    @Test fun `einfarbiges icon behaelt das zeichen und verliert die flaeche`() {
        val w = 32
        val px = IntArray(w * w) { i -> if (i % w in 12..19 && i / w in 12..19) 0xffffffff.toInt() else 0xff2040c0.toInt() }
        val m = MonoIcon.mask(px, w, w)
        assertEquals(255, m[16 * w + 16] ushr 24); assertEquals(0, m[4 * w + 4] ushr 24)
        // ohne Fläche bleibt der Umriss
        val free = MonoIcon.mask(IntArray(w * w) { i -> if (i % w in 12..19 && i / w in 12..19) 0xffffffff.toInt() else 0 }, w, w)
        assertEquals(255, free[16 * w + 16] ushr 24); assertEquals(0, free[4 * w + 4] ushr 24)
    }
}
