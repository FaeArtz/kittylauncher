package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidWidgetsTest {
    @Test fun groesseInZellen() {
        assertEquals(listOf(1, 1, 2, 2, 4, 4), listOf(0, 270, 320, 580, 1080, 5000).map { AndroidWidgets.size(it, 270f) })
    }

    @Test fun ruhigNachEinerWeile() {
        Calm.touch(1000)
        assertEquals(100, Calm.pause(100, 21_000))
        assertEquals(200, Calm.pause(100, 21_001))
        Calm.touch(21_002)
        assertEquals(100, Calm.pause(100, 21_003))
    }

    @Test fun gemeinsamesRaster() {
        // Regen (10/s) und Tier (20/s) treffen sich auf dem Zehntel
        assertEquals(1100, 1023 + untilTick(100, 1023))
        assertEquals(1100, 1051 + untilTick(50, 1051))
        // knapp davor wird übersprungen
        assertEquals(1200, 1090 + untilTick(100, 1090))
    }
}
