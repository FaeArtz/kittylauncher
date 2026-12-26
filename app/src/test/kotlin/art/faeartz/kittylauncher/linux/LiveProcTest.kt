package art.faeartz.kittylauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveProcTest {
    private fun cpuLine(stat: String, cpu: Int) = stat.lines().first { it.startsWith("cpu$cpu ") }.split(' ').drop(1).map { it.toLong() }

    @Test fun lastAusLeerlauf() {
        val p = LiveProc(2)
        // Start: 100 s seit Boot, Kern 0 war 80 s im Leerlauf, Kern 1 50 s
        p.step(100.0, listOf(80_000_000L, 50_000_000L), listOf(true, true))
        assertEquals(listOf(2000L, 0, 0, 8000, 0, 0, 0, 0, 0, 0), cpuLine(p.stat(), 0))
        // 1 s später: Kern 0 0,25 s Leerlauf (75 % Last), Kern 1 voll im Leerlauf
        val u = p.step(101.0, listOf(80_250_000L, 51_000_000L), listOf(true, true))
        assertEquals(0.75, u[0], 1e-9)
        assertEquals(0.0, u[1], 1e-9)
        assertEquals(listOf(2075L, 0, 0, 8025, 0, 0, 0, 0, 0, 0), cpuLine(p.stat(), 0))
    }

    @Test fun ausgeschalteterKernIstLeerlauf() {
        val p = LiveProc(2)
        p.step(10.0, listOf(5_000_000L, 5_000_000L), listOf(true, true))
        // Kern 1 aus: sein Zähler steht, das darf nicht als 100 % Last zählen
        val u = p.step(12.0, listOf(6_000_000L, 5_000_000L), listOf(true, false))
        assertEquals(0.5, u[0], 1e-9)
        assertEquals(0.0, u[1], 1e-9)
    }

    @Test fun nachlaufenderZaehlerBleibtImRahmen() {
        val p = LiveProc(1)
        p.step(10.0, listOf(5_000_000L), listOf(true))
        // Leerlauf springt um mehr als die verstrichene Zeit (Zähler holt nach): höchstens 100 % Leerlauf
        val u = p.step(11.0, listOf(8_000_000L), listOf(true))
        assertEquals(0.0, u[0], 1e-9)
        // Zähler kleiner als vorher (z. B. Neustart des Treibers): nie negativ
        val v = p.step(12.0, listOf(1_000_000L), listOf(true))
        assertEquals(1.0, v[0], 1e-9)
    }

    @Test fun loadFolgtDerLast() {
        val p = LiveProc(4)
        var idle = 0L
        p.step(0.0, List(4) { idle }, List(4) { true })
        // 2 Kerne voll ausgelastet, 2 im Leerlauf, 10 Minuten lang
        val idles = LongArray(4)
        for (t in 1..600) {
            idles[2] += 1_000_000; idles[3] += 1_000_000
            p.step(t.toDouble(), idles.toList(), List(4) { true })
        }
        val parts = p.loadavg(100).split(' ')
        assertEquals(2.0, parts[0].toDouble(), 0.05)
        assertTrue(parts[2].toDouble() in 1.5..2.0)
        assertTrue(p.uptime().startsWith("600.00 "))
    }

    @Test fun netzAufgeteilt() {
        val total = LiveProc.Net(1000, 10, 500, 5)
        val mobile = LiveProc.Net(300, 3, 100, 1)
        val m = LiveProc.splitNet(listOf("rmnet_data0", "wlan0", "dummy0"), total, mobile)
        assertEquals(LiveProc.Net(700, 7, 400, 4), m["wlan0"])
        assertEquals(mobile, m["rmnet_data0"])
        assertEquals(LiveProc.Net(0, 0, 0, 0), m["dummy0"])
        val dev = LiveProc.netDev(m)
        assertTrue(dev.lines().any { it.trim().startsWith("wlan0: 700 7 ") })
    }

    @Test fun nurGeaendertesSchreiben() {
        val dir = java.nio.file.Files.createTempDirectory("live").toFile()
        try {
            val files = ChangedFiles()
            val f = java.io.File(dir, "wlan0/statistics/rx_bytes")
            assertTrue(files.write(f, "1\n"))
            assertEquals(false, files.write(f, "1\n"))
            assertTrue(files.write(f, "2\n"))
            assertEquals("2\n", f.readText())
            // Schnittstelle weg und wieder da: Ordner und Datei kommen neu
            files.forget(java.io.File(dir, "wlan0")); java.io.File(dir, "wlan0").deleteRecursively()
            assertTrue(files.write(f, "2\n"))
            assertEquals("2\n", f.readText())
            files.forgetAll()
            assertTrue(files.write(f, "2\n"))
            assertEquals(listOf("rx_bytes"), f.parentFile!!.list()!!.toList())
        } finally { dir.deleteRecursively() }
    }

    @Test fun zahlAusSys() {
        val f = java.io.File.createTempFile("zahl", null)
        try {
            f.writeText("123456789012\n")
            val n = SysNumber(f)
            assertEquals(123456789012L, n.read())
            f.writeText("7\n")
            assertEquals(7L, n.read())
            n.close()
            assertEquals(-1L, SysNumber.number("x".toByteArray(), 1))
            assertEquals(-1L, SysNumber.number(ByteArray(4), -1))
            assertEquals(-1L, SysNumber(java.io.File("/gibt/es/nicht")).read())
        } finally { f.delete() }
    }
}
