package art.faeartz.kittylauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SettingsPageTest {
    @Test fun `ids sind eindeutig und unbekannte fuehren zur uebersicht`() {
        assertEquals(SettingsPage.entries.size, SettingsPage.entries.map { it.id }.toSet().size)
        for (p in SettingsPage.entries) assertEquals(p, SettingsPage.byId(p.id))
        assertNull(SettingsPage.byId(null)); assertNull(SettingsPage.byId("weg"))
    }

    @Test fun `jeder hinweis im launcher zeigt auf eine seite, die es gibt`() {
        val labels = SettingsPage.entries.map { it.label }
        val hints = File("src/main/kotlin").walk().filter { it.extension == "kt" }
            .flatMap { f -> Regex("""settings → ([a-z ]+)""").findAll(f.readText()).map { f.name to it.groupValues[1].trim() } }.toList()
        assertTrue(hints.size >= 8)
        for ((file, to) in hints) assertTrue("$file: settings → $to", labels.any { to == it || to.startsWith("$it ") })
    }
}
