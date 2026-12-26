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
}
