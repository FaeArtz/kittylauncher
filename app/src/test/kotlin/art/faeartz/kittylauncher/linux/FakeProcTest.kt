package art.faeartz.kittylauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeProcTest {
    /** btop liest "cpu" und je eine "cpuN"-Zeile pro Kern aus /proc/cpuinfo, mit mindestens 8 Feldern. */
    @Test fun statPasstZuDenKernen() {
        val lines = FakeProc.stat(8).lines()
        assertTrue(lines[0].startsWith("cpu  "))
        assertEquals((0 until 8).map { "cpu$it" }, lines.drop(1).take(8).map { it.substringBefore(' ') })
        assertTrue(lines.take(9).all { l -> l.split(Regex(" +")).drop(1).count { it.toLongOrNull() != null } == 10 })
    }

    @Test fun uptimeMitPunkt() {
        // Auch bei deutschem Locale: uptime/procps erwarten einen Punkt
        val old = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.GERMANY)
        try {
            assertEquals("12.50", FakeProc.files(2, 12.5, "6.1")["uptime"]!!.split(' ')[0])
        } finally { java.util.Locale.setDefault(old) }
    }

    @Test fun gesperrtErkennen() {
        assertTrue(!FakeProc.readable("/gibt/es/nicht"))
    }
}
