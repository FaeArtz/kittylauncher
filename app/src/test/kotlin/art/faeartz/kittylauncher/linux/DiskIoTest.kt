package art.faeartz.kittylauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiskIoTest {
    @Test fun liestProcIo() {
        assertEquals(4096L to 512L, DiskIo.parse("rchar: 9\nwchar: 9\nsyscr: 1\nread_bytes: 4096\nwrite_bytes: 512\ncancelled_write_bytes: 7\n"))
        assertNull(DiskIo.parse("quatsch"))
    }

    @Test fun zaehltNurVorwaerts() {
        val d = DiskIo()
        d.step(mapOf(1 to (1000L to 10L), 2 to (500L to 0L)))
        assertEquals(1500L, d.read)
        // 2 ist beendet, 1 hat weiter gelesen
        d.step(mapOf(1 to (1600L to 30L)))
        assertEquals(2100L, d.read)
        assertEquals(30L, d.written)
        // PID 1 neu vergeben: der neue Prozess zählt ab null
        d.step(mapOf(1 to (100L to 0L)))
        assertEquals(2200L, d.read)
        assertEquals(30L, d.written)
    }

    @Test fun fstabNurWennLeer() {
        assertEquals("# Static\n" + DiskIo.MTAB, DiskIo.fstab("# Static\n"))
        assertEquals(DiskIo.MTAB, DiskIo.fstab(""))
        assertNull(DiskIo.fstab("# x\n/dev/sda1 / ext4 rw 0 1\n"))
        assertNull(DiskIo.fstab(DiskIo.fstab("")!!))
    }

    @Test fun formatWieDerKernel() {
        val d = DiskIo().apply { step(mapOf(1 to (5120L to 1024L))) }
        val f = d.stat().split(" ")
        assertEquals(11, f.size)
        assertEquals("10", f[2])
        assertEquals("2", f[6])
        assertEquals("phone", DiskIo.diskstats(d.stat()).trim().split(Regex("\\s+"))[2])
    }
}
