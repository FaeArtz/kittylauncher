package art.faeartz.kittylauncher.wayland

import art.faeartz.kittylauncher.wayland.TouchRouter.Finger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchRouterTest {
    private val log = mutableListOf<String>()
    private val router = TouchRouter(object : TouchSink {
        override fun down(slot: Int, x: Float, y: Float) { log += "down $slot" }
        override fun motion(slot: Int, x: Float, y: Float) { log += "motion $slot" }
        override fun up(slot: Int) { log += "up $slot" }
        override fun frame() { log += "frame" }
        override fun cancel() { log += "cancel" }
        override fun dropMouse() { log += "drop" }
    })
    private val a = Finger(0, 1f, 1f)
    private val b = Finger(1, 9f, 9f)

    @Test fun einFingerBleibtMaus() {
        assertFalse(router.down(listOf(a)))
        assertFalse(router.move(listOf(a)))
        assertFalse(router.up(0))
        assertTrue(log.isEmpty())
    }

    @Test fun abDemZweitenAlleFinger() {
        router.down(listOf(a))
        assertTrue(router.down(listOf(a, b)))
        assertTrue(router.move(listOf(a, b)))
        assertTrue(router.up(1))
        // der übrige Finger wird nicht mitten in der Geste wieder Maus
        assertTrue(router.move(listOf(a)))
        assertTrue(router.up(0))
        assertFalse(router.active)
        assertEquals(listOf("drop", "down 0", "down 1", "frame", "motion 0", "motion 1", "frame", "up 1", "frame",
            "motion 0", "frame", "up 0", "frame"), log)
        assertFalse(router.down(listOf(a)))
    }

    @Test fun direktSchonDerErste() {
        router.direct = true
        assertTrue(router.down(listOf(a)))
        assertTrue(router.cancel())
        assertFalse(router.active)
        assertEquals(listOf("drop", "down 0", "frame", "cancel"), log)
    }
}
