package art.faeartz.kittylauncher.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentsTest {
    @Test fun quoting() {
        assertEquals("'it'\\''s'", Shell.quote("it's"))
        assertEquals("'\$(rm -rf /)'", Shell.quote("\$(rm -rf /)"))
    }

    @Test fun befehle() {
        assertEquals("claude 'räum /tmp auf'", Agent.Claude.command("räum /tmp auf"))
        assertEquals("opencode --prompt 'hi'", Agent.OpenCode.command(" hi "))
        assertEquals("codex", Agent.Codex.command(""))
        for (a in listOf(Agent.Copilot, Agent.Gemini, Agent.Qwen)) assertEquals("${a.binary} -i 'it'\\''s'", a.command("it's"))
        // --prompt heißt bei Crush etwas anderes (eingebaute Vorlage ersetzen), "crush run" fragt nicht nach Erlaubnis
        assertEquals("crush", Agent.Crush.command("hi"))
        assertEquals(Agent.entries.size, Agent.entries.map { it.id }.toSet().size)
    }

    @Test fun installiertBeiBedarf() {
        val s = Agent.Codex.install
        // npm führt Installationsskripte nur noch mit Erlaubnis aus; ohne startet opencode nicht
        assertTrue(s.contains("npm install -g --allow-scripts=@openai/codex @openai/codex"))
        // -S ohne -yu wäre ein Teil-Upgrade: neues Node gegen altes openssl
        assertTrue(s.contains("pacman -Syu --needed --noconfirm nodejs npm"))
        assertTrue("sudo" !in s)
        val run = Agent.Codex.runOrHint("hallo")
        assertTrue(run.startsWith("codex 'hallo' || "))
        // Hinweis nur, wenn nicht einmal --version geht
        assertTrue(run.contains("codex --version >/dev/null 2>&1 || echo"))
    }
}
