package art.faeartz.kittylauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GpuTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun umgebungNurWennAn() {
        var on = false
        val p = Proot(File("/x"), tmp.root, gpu = { on })
        assertTrue(p.guestEnv().none { it.startsWith("VK_DRIVER_FILES") })
        on = true
        assertTrue("MESA_LOADER_DRIVER_OVERRIDE=zink" in p.guestEnv())
        assertTrue("LIBGL_ALWAYS_SOFTWARE=1" in p.guestEnv())
    }

    /** Sonst käme die Umgebung bei einem eigenen Benutzer (su -w) nicht an. */
    @Test fun suBehaeltDieVariablen() {
        val kept = Proot.KEEP_ENV.split(",")
        assertTrue(kept.containsAll(Gpu.ENV.keys))
    }

    @Test fun treiberNurBeiNeuerVersion() {
        val opened = mutableListOf<String>()
        fun install(v: String) = Gpu.install(tmp.root, v) { opened += it; "$v $it".byteInputStream() }
        install("a"); install("a")
        assertEquals(2, opened.size)
        install("b")
        val dir = File(tmp.root, "usr/local/lib/kitty-gpu")
        assertEquals("b libvulkan_freedreno.so", File(dir, "libvulkan_freedreno.so").readText())
        assertTrue(File(dir, "kitty-gpu-check").canExecute())
        assertEquals("/usr/local/lib/kitty-gpu/libvulkan_freedreno.so",
            org.json.JSONObject(File(dir, "icd.json").readText()).getJSONObject("ICD").getString("library_path"))
    }

    @Test fun paketeErkannt() {
        val local = File(tmp.root, "var/lib/pacman/local").apply { mkdirs() }
        File(local, "mesa-1:26.3.3-1").mkdirs()
        File(local, "vulkan-icd-loader-extra-1-1").mkdirs()
        assertFalse(Gpu.packagesInstalled(tmp.root))
        File(local, "vulkan-icd-loader-1.4.370.0-1").mkdirs()
        assertTrue(Gpu.packagesInstalled(tmp.root))
    }
}
