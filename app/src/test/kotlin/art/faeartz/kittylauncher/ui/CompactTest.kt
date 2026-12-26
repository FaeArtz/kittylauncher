package art.faeartz.kittylauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactTest {
    @Test fun nurNiedrigeBildschirme() {
        assertTrue(Compact.of(339))
        assertFalse(Compact.of(800))
    }

    @Test fun favoritenPassen() {
        assertEquals(6, Compact.perRow(6, compact = false))
        assertEquals(3, Compact.perRow(6, compact = true))
        assertEquals(3, Compact.perRow(5, compact = true))
        assertEquals(4, Compact.perRow(4, compact = true))
        assertEquals(1, Compact.perRow(0, compact = true))
    }
}
