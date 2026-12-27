package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TiltTest {
    @Test fun untenBleibtUntenWennSichDerBildschirmDreht() {
        assertEquals(0f to 9f, Tilt.down(-0f, 9f, 0).let { (x, y) -> x + 0f to y })
        // Handy nach links gelegt (rechte Kante oben), Bild hat sich mitgedreht: Sensor meldet x = 9
        assertEquals(0f to 9f, Tilt.down(9f, 0f, 1))
        assertEquals(0f to 9f, Tilt.down(-9f, 0f, 3).let { (x, y) -> x + 0f to y })
        assertEquals(0f to 9f, Tilt.down(0f, -9f, 2))
        // Rechte Kante unten, Bild gedreht nicht mit: unten ist rechts
        assertEquals(9f, Tilt.down(-9f, 0f, 0).first, 0f)
    }

    @Test fun schwapptUeberUndKommtZurRuhe() {
        val s = Slosh(); s.aim(9.81f, 0f)
        var most = 0f
        repeat(300) { s.step(0.033f); most = maxOf(most, s.x) }
        assertTrue("$most", most > 1.05f && most < 1.6f)
        assertEquals(1f, s.x, 0.01f); assertEquals(0f, s.y, 0.01f)
    }

    @Test fun flachHeisstAufrecht() {
        val s = Slosh(); s.aim(9.81f, 0f); s.step(1f); s.aim(0.1f, -0.1f); s.step(1f)
        assertEquals(1f, s.y, 0.05f)
    }

    @Test fun schalterAusDerQuelle() {
        val src = "widget \"w\" {\n  state a = true persist  // switch: do it\n  state b = false persist // nur ein Kommentar\n  state c = 1 persist // switch: nein\n}"
        assertEquals(listOf(Switch("a", true, "do it")), Switch.of(src))
    }
}
