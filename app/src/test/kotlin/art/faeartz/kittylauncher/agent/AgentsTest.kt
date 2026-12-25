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
        assertTrue(s.contains("pacman -S --needed --noconfirm nodejs npm"))
        assertTrue(s.contains("npm install -g @openai/codex"))
        assertTrue(s.endsWith("codex 'hallo'"))
        assertEquals("codex 'hallo'", Agent.Codex.installAndRun("hallo", installed = true))
    }
}
