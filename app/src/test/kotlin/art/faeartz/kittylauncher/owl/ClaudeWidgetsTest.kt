package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClaudeWidgetsTest {
    @Test fun erstDasLetzteTrenntDieVerbindung() {
        assertFalse(Widgets.lastWithClaude("asset:claude-rings.owl", listOf("asset:agent-room.owl")))
        assertTrue(Widgets.lastWithClaude("asset:claude-rings.owl", listOf("asset:uhr.owl")))
        assertFalse(Widgets.lastWithClaude("asset:uhr.owl", emptyList()))
    }

    @Test fun alleMitDemSkriptStehenInDerListe() {
        val using = File("src/main/assets/widgets").listFiles().orEmpty().filter { "kitty-claude" in it.readText() }.map { "asset:${it.name}" }.toSet()
        assertEquals(using, Widgets.CLAUDE)
    }
}
