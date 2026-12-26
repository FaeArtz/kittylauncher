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
    }

    @Test fun installiertBeiBedarf() {
        val s = Agent.Codex.installAndRun("hallo", installed = false)
        // npm führt Installationsskripte nur noch mit Erlaubnis aus; ohne startet opencode nicht
        assertTrue(s.contains("npm install -g --allow-scripts=@openai/codex @openai/codex"))
        // -S ohne -yu wäre ein Teil-Upgrade: neues Node gegen altes openssl
        assertTrue(s.contains("pacman -Syu --needed --noconfirm nodejs npm"))
        assertTrue(s.endsWith("codex 'hallo'"))
        val ok = Agent.Codex.installAndRun("hallo", installed = true)
        assertTrue(ok.startsWith("codex 'hallo' || "))
        // Reparatur nur, wenn nicht einmal --version geht
        assertTrue(ok.contains("codex --version >/dev/null 2>&1 || {"))
        assertTrue(ok.contains("npm install -g --allow-scripts=@openai/codex @openai/codex"))
    }
}
