package art.faeartz.kittylauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TermFontTest {
    @Test fun nurProgrammeDieEsBrauchen() {
        assertEquals(80, TermFont.columnsFor(listOf("btop")))
        assertEquals(80, TermFont.columnsFor(listOf("/usr/bin/btop", "--utf-force")))
        assertEquals(0, TermFont.columnsFor(listOf("vim"))); assertEquals(0, TermFont.columnsFor(emptyList()))
    }

    @Test fun halbeSchritteInGrenzen() {
        assertEquals(7.5f, TermFont.step(7.4f), 0f); assertEquals(4f, TermFont.step(1f), 0f); assertEquals(40f, TermFont.step(99f), 0f)
    }
}
