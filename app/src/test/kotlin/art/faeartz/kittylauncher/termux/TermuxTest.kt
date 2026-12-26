package art.faeartz.kittylauncher.termux

import art.faeartz.kittylauncher.apps.Route
import art.faeartz.kittylauncher.apps.route
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TermuxTest {
    @Test fun argumente() {
        assertArrayEquals(arrayOf("-c", "echo hi"), TermuxIntents.backgroundArgs("echo hi"))
        assertArrayEquals(arrayOf("-lc", "htop; exec bash -l"), TermuxIntents.sessionArgs("htop"))
        assertEquals("/data/data/com.termux/files/usr/bin/bash", TermuxIntents.BASH)
    }

    @Test fun ergebnis() {
        val ok = TermuxIntents.result("ok\n", "", 0, -1, null)
        assertEquals("ok\n", ok.out); assertEquals(0, ok.code)
        val fail = TermuxIntents.result("", "nope", 2, -1, "")
        assertEquals(2, fail.code); assertEquals("nope", fail.err)
        // Termux selbst lehnt ab (allow-external-apps fehlt)
        val denied = TermuxIntents.result(null, null, null, 1, "\nThe allow-external-apps property must be set to true\nmore")
        assertEquals(127, denied.code)
        assertTrue(denied.err, denied.err.startsWith("termux: The allow-external-apps property"))
        assertTrue(denied.err.endsWith("(in termux: allow-external-apps = true)"))
    }

    @Test fun shortcuts() {
        val list = TermuxIntents.parseShortcuts("zeit.sh\nbackup\ntasks/sync.sh\n.versteckt\n../x\n\n")
        assertEquals(listOf("backup", "sync", "zeit"), list.map { it.name })
        assertEquals("/data/data/com.termux/files/home/.shortcuts/tasks/sync.sh", list[1].path)
        assertTrue(list[1].background)
        assertTrue(!list[0].background)
    }

    @Test fun praefixInDerLeiste() {
        assertEquals(Route.Termux("htop"), route("tx htop", emptyList()))
        assertEquals(Route.Termux(""), route("tx", emptyList()))
        assertEquals(Route.Termux("pkg upgrade -y"), route("  tx   pkg upgrade -y ", emptyList()))
        assertEquals(Route.Termux("uname -A"), route("TX uname -A", emptyList()))
        assertEquals(Route.Termux(""), route("Tx", emptyList()))
        // "txt" ist kein Präfix
        assertTrue(route("txt datei öffnen", emptyList()) is Route.Ask)
    }

    @Test fun agentFragtVorDerInstallation() {
        val c = TermuxIntents.agentCommand("claude", "@anthropic-ai/claude-code", "Claude Code", "claude 'hi'")
        assertTrue(c, c.startsWith("if command -v claude >/dev/null || {"))
        assertTrue(c.contains("read -r -p '→ Claude Code is missing in termux."))
        assertTrue(c.contains("pkg install -y nodejs && npm install -g '@anthropic-ai/claude-code'"))
        assertTrue(c.endsWith("then claude 'hi'; fi"))
        assertTrue("exit" !in c)
    }

    /** Das erzeugte Skript ist gültiges bash und verhält sich wie gedacht (lokal mit bash). */
    @Test fun agentSkriptLaeuftInBash() {
        val fake = "kittylauncher-nicht-da-${System.nanoTime()}"
        val c = TermuxIntents.agentCommand(fake, "x", "X", "echo lief")
        val shells = listOf("/bin/bash", "/usr/bin/bash").map(::File).firstOrNull { it.canExecute() } ?: return
        val p = ProcessBuilder(shells.path, "-c", "$c; echo weiter").redirectErrorStream(true).start()
        p.outputStream.use { it.write("n\n".toByteArray()) }
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        assertTrue(out, out.contains("weiter"))
        assertTrue(out, !out.contains("lief"))
        val ok = TermuxIntents.agentCommand("true", "x", "X", "echo lief")
        val q = ProcessBuilder(shells.path, "-c", ok).redirectErrorStream(true).start()
        assertEquals("lief\n", q.inputStream.bufferedReader().readText())
    }

    @Test fun listeSkriptLaeuftInBash() {
        val shells = listOf("/bin/bash", "/usr/bin/bash").map(::File).firstOrNull { it.canExecute() } ?: return
        val home = kotlin.io.path.createTempDirectory().toFile()
        File(home, ".shortcuts/tasks").mkdirs()
        File(home, ".shortcuts/a.sh").writeText("echo a")
        File(home, ".shortcuts/tasks/b.sh").writeText("echo b")
        val pb = ProcessBuilder(shells.path, "-c", TermuxIntents.LIST_SHORTCUTS).redirectErrorStream(true)
        pb.environment()["HOME"] = home.path
        val p = pb.start()
        assertEquals("a.sh\ntasks/b.sh\n", p.inputStream.bufferedReader().readText())
        assertEquals(0, p.waitFor())
        val empty = ProcessBuilder(shells.path, "-c", TermuxIntents.LIST_SHORTCUTS).apply { environment()["HOME"] = "/nonexistent" }.start()
        assertEquals(0, empty.waitFor())
        home.deleteRecursively()
    }
}
