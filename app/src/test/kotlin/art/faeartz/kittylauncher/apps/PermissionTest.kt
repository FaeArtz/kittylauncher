package art.faeartz.kittylauncher.apps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionTest {
    @Test fun `jede erlaubnis im manifest ist erklaert, und keine zu viel`() {
        val manifest = Regex("""<uses-permission\s+android:name="[\w.]+\.(\w+)"""").findAll(File("src/main/AndroidManifest.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(manifest, Permission.entries.flatMap { it.names.toList() }.toSet() + Permission.QUIET.keys)
    }

    @Test fun `dienste, die android noch nicht zeigt, fuehren erst zum schalter dafuer`() {
        assertEquals(SettingsPage.HOME, Permission.LOCK.firstStep(lockGesture = false, screenArea = true))
        assertEquals(null, Permission.LOCK.firstStep(lockGesture = true, screenArea = false))
        assertEquals(SettingsPage.PURR, Permission.SCREEN.firstStep(lockGesture = true, screenArea = false))
        assertEquals(null, Permission.SCREEN.firstStep(lockGesture = false, screenArea = true))
        // Ein neuer ausgeschalteter Bedienungshilfe-Dienst im Manifest braucht hier auch einen ersten Schritt
        val hidden = Regex("""<service\b[^>]*>""").findAll(File("src/main/AndroidManifest.xml").readText())
            .count { "android:enabled=\"@bool/accessibility_listed\"" in it.value && "BIND_ACCESSIBILITY_SERVICE" in it.value }
        assertEquals(hidden, Permission.entries.count { it.firstStep(lockGesture = false, screenArea = false) != null })
    }

    @Test fun `seiten von android werden nur abgesichert geoeffnet`() {
        val bare = File("src/main/kotlin").walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { Regex("""startActivity\(\s*Intent\((android\.provider\.)?Settings\.""").containsMatchIn(it) && "runCatching" !in it }.map { "${f.name}: ${it.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), bare)
    }

    @Test fun `ein sofortiges nein ohne dialog fuehrt in die einstellungen`() {
        assertEquals(true, PermissionAsk.silent(took = 120, rationale = false))
        assertEquals(false, PermissionAsk.silent(took = 2500, rationale = false))
        assertEquals(false, PermissionAsk.silent(took = 120, rationale = true))
    }

    @Test fun `rechte werden nur so erfragt, dass ein stummes nein auffaellt`() {
        val bare = File("src/main/kotlin").walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { Regex("""\.launch\([\w.]*(Manifest\.permission|PERMISSION)""").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" }
        }.toList()
        // Das Terminal fragt nur einmal nebenbei, dahinter steht kein Knopf
        assertEquals(listOf("TerminalActivity.kt: askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)"), bare)
    }
}
