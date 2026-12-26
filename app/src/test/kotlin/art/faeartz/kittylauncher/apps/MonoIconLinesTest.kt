package art.faeartz.kittylauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonoIconLinesTest {
    @Test fun `Linien-Icon mit Rahmen am Rand bleibt sichtbar`() {
        // weißer Rahmen genau dort, wo sonst die Fläche gemessen wird, innen und außen durchsichtig
        val w = 48
        val px = IntArray(w * w) { i -> val x = i % w; val y = i / w; if ((x == 6 || x == 41) && y in 6..41 || (y == 6 || y == 41) && x in 6..41) -1 else 0 }
        val m = MonoIcon.mask(px, w, w)
        assertTrue((m[6 * w + 20] ushr 24) > 200)
        assertEquals(0, m[24 * w + 24] ushr 24)
    }

    private fun icon(of: (Int, Int) -> Long) = IntArray(48 * 48) { of(it % 48, it / 48).toInt() }
    private fun IntArray.a(x: Int, y: Int) = this[y * 48 + x] ushr 24

    @Test fun `einfarbiges Zeichen ist überall kräftig, auch ein dunkles`() {
        val m = MonoIcon.shape(icon { x, _ -> if (x in 10..30) 0xff181717 else 0 })
        assertEquals(255, m.a(20, 20)); assertEquals(0, m.a(40, 20))
    }

    @Test fun `der größte Ton wird der kräftige`() {
        val m = MonoIcon.shape(icon { x, _ -> if (x < 8) 0 else if (x < 38) 0xff101010 else 0xffffffff })
        assertTrue(m.a(20, 20) > 240); assertTrue(m.a(45, 20) in 60..100)
    }

    @Test fun `Zeichen auf Fläche, Foto ohne Fläche`() {
        val sign = MonoIcon.mask(icon { x, y -> if (x in 18..30 && y in 18..30) 0xffffffff else 0xffef3939 }, 48, 48)
        assertTrue(sign.a(24, 24) > 240); assertEquals(0, sign.a(3, 24))
        // buntes Bild bis zum Rand: nichts fällt weg
        val photo = MonoIcon.mask(icon { x, y -> if ((x / 6 + y / 6) % 2 == 0) 0xff204080 else 0xfff0d060 }, 48, 48)
        assertTrue(photo.all { it ushr 24 > 60 })
    }

    @Test fun `Rand um das Zeichen`() {
        val b = MonoIcon.bounds(icon { x, y -> if (x in 5..9 && y in 20..40) 0xffffffff else 0 }, 48, 48)
        assertEquals(listOf(5, 20, 10, 41), b!!.toList())
        assertEquals(null, MonoIcon.bounds(IntArray(48 * 48), 48, 48))
    }

    @Test fun `Kante und Schatten eines Kreises zählen nicht zum Zeichen`() {
        fun far(x: Int, y: Int) = (x - 24) * (x - 24) + (y - 24) * (y - 24)
        val m = MonoIcon.mask(icon { x, y -> if (far(x, y) > 23 * 23) 0 else if (far(x, y) > 21 * 21) 0xffa0a0a0 else if (x in 20..28 && y in 18..30) 0xff2060ff else 0xfff0f0f0 }, 48, 48, rim = true)
        assertTrue(m.a(24, 24) > 240)
        for (y in 0 until 48) for (x in 0 until 48) if (far(x, y) > 19 * 19) assertEquals(0, m.a(x, y))
    }
}
