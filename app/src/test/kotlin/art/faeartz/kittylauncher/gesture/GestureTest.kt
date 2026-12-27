package art.faeartz.kittylauncher.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureTest {
    @Test fun unbekanntesMachtNichts() {
        assertEquals(Gesture.NONE, Gesture.of(null)); assertEquals(Gesture.NONE, Gesture.of("weg")); assertEquals(Gesture.LOCK, Gesture.of("lock"))
    }

    @Test fun appMitSchluessel() {
        // Schlüssel enthalten selbst Doppelpunkte
        val g = Gesture.app("android:org.example/.Main")
        assertEquals(Gesture.APP, Gesture.of(g)); assertEquals("android:org.example/.Main", Gesture.appKey(g))
        assertNull(Gesture.appKey("app")); assertNull(Gesture.appKey("app:")); assertNull(Gesture.appKey("lock"))
    }
}
