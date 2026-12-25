package art.faeartz.kittylauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestConfigTest {
    private val arch = """
        [options]
        HoldPkg     = pacman glibc
        Architecture = aarch64
        CheckSpace
        ParallelDownloads = 5
        DownloadUser = alpm
        #DisableSandboxFilesystem
        #DisableSandboxSyscalls

        [core]
        Include = /etc/pacman.d/mirrorlist
    """.trimIndent() + "\n"

    // Ausschnitt aus dem echten Arch-ARM-Image (pacman 7.1)
    @Test fun pacmanOhneSandboxUndDownloadUser() {
        val out = GuestConfig.pacmanConf(arch)
        assertTrue(out.startsWith("[options]\nDisableSandbox\nDisableDownloadTimeout\nHoldPkg"))
        assertTrue("DownloadUser" !in out)
        assertTrue("CheckSpace" !in out)
        assertEquals(1, out.lines().count { it == "DisableSandbox" })
        assertTrue(out.contains("[core]\nInclude = /etc/pacman.d/mirrorlist"))
        // Feinere Schalter von pacman 7.1 bleiben, wie sie sind
        assertTrue(out.contains("#DisableSandboxFilesystem\n#DisableSandboxSyscalls"))
        assertTrue(out.contains("ParallelDownloads = 5"))
    }

    @Test fun pacmanZweimalAnwendenAendertNichts() {
        val once = GuestConfig.pacmanConf(arch)
        assertEquals(once, GuestConfig.pacmanConf(once))
    }

    @Test fun machineIdNurWennLeer() {
        assertEquals("abc\n", GuestConfig.machineId("", { "abc" }))
        assertEquals("abc\n", GuestConfig.machineId(null, { "abc" }))
        assertNull(GuestConfig.machineId("1234\n", { "abc" }))
    }
}
