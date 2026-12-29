package art.faeartz.kittylauncher.apps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionTest {
    @Test fun `jede erlaubnis im manifest ist erklaert, und keine zu viel`() {
        val manifest = Regex("""<uses-permission\s+android:name="[\w.]+\.(\w+)"""").findAll(File("src/main/AndroidManifest.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(manifest, Permission.entries.flatMap { it.names.toList() }.toSet() + Permission.QUIET.keys)
    }

    @Test fun `sperren erlaubt man direkt, bildschirmsteuerung erst nach dem schalter unter purr`() {
        assertEquals(null, Permission.LOCK.firstStep(screenArea = false))
        assertEquals(SettingsPage.PURR, Permission.SCREEN.firstStep(screenArea = false))
        assertEquals(null, Permission.SCREEN.firstStep(screenArea = true))
    }

    @Test fun `jeder verborgene dienst wird gezeigt, bevor die bedienungshilfen aufgehen`() {
        // Ein neuer Dienst im Manifest braucht auch hier eine Zeile, sonst endet der Tipp vor einer Liste ohne Eintrag
        val hidden = Regex("""<service\b[^>]*>""").findAll(File("src/main/AndroidManifest.xml").readText())
            .count { "android:enabled=\"@bool/accessibility_listed\"" in it.value && "BIND_ACCESSIBILITY_SERVICE" in it.value }
        val section = File("src/main/kotlin/art/faeartz/kittylauncher/apps/PermissionSection.kt").readText()
        assertEquals(hidden, Regex("""Service\.setAvailable\(from, true\); Intent\(Settings\.ACTION_ACCESSIBILITY_SETTINGS\)""").findAll(section).count())
    }

    @Test fun `ohne sperr-geste bleibt ein erlaubter dienst an`() {
        // setAvailable(…, false) schaltet den Dienst aus. Beim Start und beim Ändern anderer Gesten darf das nie passieren
        val calls = File("src/main/kotlin").walk().filter { it.extension == "kt" && it.name != "LockService.kt" }.flatMap { f ->
            f.readLines().filter { "LockService.setAvailable(" in it && "true)" !in it }.map { "${f.name}: ${it.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), calls)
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
