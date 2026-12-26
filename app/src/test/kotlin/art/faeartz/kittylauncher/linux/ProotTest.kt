package art.faeartz.kittylauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProotTest {
    private val p = Proot(File("/data/app/lib/arm64"), File("/data/user/0/k/files"), timeZone = "Europe/Berlin")

    @Test fun startetProotAusNativeDirMitRootfs() {
        val a = p.shellArgv()
        assertEquals("/data/app/lib/arm64/libproot.so", a[0])
        val r = a.indexOf("-r")
        assertEquals("/data/user/0/k/files/arch", a[r + 1])
        assertEquals(listOf("/bin/bash", "-lc", "${Proot.ON_SHELL_START}; exec /bin/bash -l"), a.takeLast(3))
    }

    @Test fun gastUmgebungIstSauber() {
        val a = p.shellArgv()
        val envStart = a.indexOf("-i") + 1
        val env = a.subList(envStart, a.size - 3)
        assertTrue(env.all { '=' in it })
        assertTrue("TZ=Europe/Berlin" in env)
        assertTrue("TERM=xterm-256color" in env)
    }

    @Test fun bindsHabenHostUndGast() {
        val a = p.argv(listOf("true"))
        val binds = a.indices.filter { a[it] == "-b" }.map { a[it + 1] }
        assertTrue("/data/user/0/k/files/tmp:/tmp" in binds)
        assertTrue("/data/user/0/k/files/sys:/sys" in binds)
        assertTrue("/proc" in binds)
        assertTrue("/data/user/0/k/files/xdg:/run/user/0" in binds)
    }

    @Test fun waylandUmgebung() {
        val env = p.guestEnv()
        assertTrue("WAYLAND_DISPLAY=wayland-0" in env)
        assertTrue("XDG_RUNTIME_DIR=/run/user/0" in env)
    }

    /** Der Socket liegt im eingebundenen Ordner, und die Variable übersteht den Wechsel zum eigenen Benutzer. */
    @Test fun tonFindetDenServer() {
        assertEquals("/data/user/0/k/files/xdg/pulse/native", p.soundSocket.path)
        assertTrue("PULSE_SERVER=unix:/run/user/0/pulse/native" in p.guestEnv())
        assertTrue("PULSE_SERVER" in Proot.KEEP_ENV.split(","))
    }

    @Test fun hostEnvZeigtAufLoader() {
        assertEquals("/data/app/lib/arm64/libproot-loader.so", p.hostEnv()["PROOT_LOADER"])
        assertEquals("/data/app/lib/arm64", p.hostEnv()["LD_LIBRARY_PATH"])
    }

    @Test fun gastSkripteLandenAusfuehrbarInUsrLocalBin() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            File(dir, "arch/usr").mkdirs()
            val q = Proot(File("/x"), dir, guestScripts = { mapOf("kitty-mirrors" to "#!/bin/bash\necho hi\n") })
            q.prepare()
            val f = File(dir, "arch/usr/local/bin/kitty-mirrors")
            assertEquals("#!/bin/bash\necho hi\n", f.readText())
            assertTrue(f.canExecute())
            // ohne Rootfs nichts anlegen
            val empty = kotlin.io.path.createTempDirectory().toFile()
            Proot(File("/x"), empty, guestScripts = { mapOf("a" to "b") }).prepare()
            assertTrue(!File(empty, "arch/usr").exists())
            empty.deleteRecursively()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun shellMitBefehlBleibtOffen() {
        val a = p.shellArgv("claude 'hi'")
        assertEquals(listOf("/bin/bash", "-lc", "${Proot.ON_SHELL_START}; claude 'hi'; exec /bin/bash -l"), a.takeLast(3))
    }

    @Test fun appsUeberlebenIhrenStarter() {
        assertTrue("--kill-on-exit" !in p.process("foot", keepChildren = true).command())
        assertTrue("--kill-on-exit" in p.process("true").command())
    }

    @Test fun killOnExitAbschaltbar() {
        assertTrue("--kill-on-exit" in p.argv(listOf("x")))
        assertTrue("--kill-on-exit" !in p.argv(listOf("x"), killOnExit = false))
    }

    @Test fun raeumtNurResteToterProotProzesse() {
        val base = java.nio.file.Files.createTempDirectory("kl").toFile()
        try {
            val outside = java.io.File(base, "wichtig").apply { mkdirs(); resolve("datei").writeText("x") }
            val p = Proot(java.io.File(base, "lib"), java.io.File(base, "files"))
            fun dir(n: String) = java.io.File(p.tmpDir, n).apply { mkdirs(); resolve("unter").mkdirs() }
            val dead = dir("proot-11-Ab3dE9"); val live = dir("proot-22-Ab3dE9"); val other = dir("proot-notizen")
            java.nio.file.Files.createSymbolicLink(java.io.File(dead, "link").toPath(), outside.toPath())
            java.nio.file.Files.createSymbolicLink(java.io.File(p.tmpDir, "proot-33-Ab3dE9").toPath(), outside.toPath())
            p.clearLeftovers { it == "22" }
            org.junit.Assert.assertFalse(dead.exists())
            org.junit.Assert.assertTrue(live.exists() && other.exists())
            org.junit.Assert.assertTrue(outside.resolve("datei").exists())
        } finally { base.deleteRecursively() }
    }
}
