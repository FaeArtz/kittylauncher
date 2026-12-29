package art.faeartz.kittylauncher.owl

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DraftsTest {
    @Test fun `aus dem Namen wird nie ein Pfad`() {
        assertEquals("moon-phase.owl", Drafts.safeName("moon-phase.owl"))
        assertEquals("x.owl", Drafts.safeName("../../x.owl"))
        assertEquals("my-moon.owl", Drafts.safeName("my moon"))
        assertEquals("widget.owl", Drafts.safeName("...owl"))
        assertNotNull(Catalog.fileOf(File("/x"), Draft(Drafts.safeName("ä/ö.owl"), "").id))
    }

    @Test fun `die Beispiele gibt es`() {
        for (e in Drafts.EXAMPLES) assertTrue(e, File("src/main/assets/widgets/$e.owl").isFile)
    }

    @Test fun `die Anleitung nennt den Befehl`() {
        assertTrue(File("src/main/assets/guest/WIDGETS.md").readText().contains("purr widget"))
        assertTrue(Drafts.words(" a moon ").endsWith("a moon"))
    }
}
