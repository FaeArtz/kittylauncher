package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Test

class SmallShaderTest {
    @Test fun bildschirmpunkteJePixel() {
        assertEquals(1, SmallShader.scale(900f, 0f))
        assertEquals(1, SmallShader.scale(100f, 118f))
        assertEquals(4, SmallShader.scale(436f, 118f))
        assertEquals(16, SmallShader.scale(90000f, 10f))
    }

    @Test fun plaetzeAufDemBlattUeberlappenNie() {
        val taken = ArrayList<IntArray>()
        val sizes = listOf(265 to 118, 265 to 112, 125 to 92, 125 to 150, 265 to 112, 125 to 150, 60 to 40)
        for ((w, h) in sizes) {
            val (x, y) = SmallShader.freeSpot(taken, w, h, 800, 512) ?: error("kein Platz für $w×$h")
            org.junit.Assert.assertTrue(taken.none { x < it[2] && it[0] < x + w && y < it[3] && it[1] < y + h })
            taken += intArrayOf(x, y, x + w, y + h)
        }
        org.junit.Assert.assertNull(SmallShader.freeSpot(taken, 801, 10, 800, 512))
        org.junit.Assert.assertNull(SmallShader.freeSpot(listOf(intArrayOf(0, 0, 800, 512)), 1, 1, 800, 512))
    }
}
