package art.faeartz.kittylauncher.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetTest {
    @Test fun schwungEntscheidetVorWeg() {
        assertTrue(Sheet.target(0.05f, -800f, wasOpen = false))
        assertFalse(Sheet.target(0.95f, 800f, wasOpen = true))
    }

    @Test fun langsamZaehltDerWeg() {
        assertFalse(Sheet.target(0.1f, 0f, wasOpen = false)); assertTrue(Sheet.target(0.3f, 0f, wasOpen = false))
        assertTrue(Sheet.target(0.9f, 0f, wasOpen = true)); assertFalse(Sheet.target(0.7f, 0f, wasOpen = true))
    }

    @Test fun folgtDemFingerUndNimmtNichtMehrAlsNoetig() {
        val s = Sheet(CoroutineScope(Dispatchers.Unconfined), 1f).apply { height = 1000f }
        assertEquals(-250f, s.drag(-250f), 0.01f); assertEquals(0.25f, s.progress, 0.001f)
        // Nur bis zum Anschlag verbraucht, der Rest gehört der Liste
        assertEquals(-750f, s.drag(-900f), 0.1f); assertEquals(1f, s.progress, 0f)
    }
}
