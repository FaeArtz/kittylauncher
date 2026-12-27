package art.faeartz.kittylauncher

import art.faeartz.kittylauncher.apps.Group
import art.faeartz.kittylauncher.apps.LaunchItem
import org.junit.Assert.assertEquals
import org.junit.Test

class AppMatchTest {
    private fun app(label: String) = LaunchItem.AndroidApp(label, "p.$label", "A", Group.Other)
    private val apps = listOf(app("Signal"), app("Firefox"), app("Google Maps"), app("Termux"), app("Discord"))

    @Test fun leereSucheSortiertAlphabetisch() {
        assertEquals(listOf("Discord", "Firefox", "Google Maps", "Signal", "Termux"), matchApps(apps, "  ").map { it.label })
    }

    @Test fun anfangVorWortanfangVorMitte() {
        assertEquals(listOf("Mastodon", "Google Maps", "Termux"), matchApps(apps + app("Mastodon"), "m").map { it.label })
    }

    @Test fun grossKleinEgal() {
        assertEquals(listOf("Firefox"), matchApps(apps, "FIRE").map { it.label })
    }

    @Test fun keinTrefferIstLeer() {
        assertEquals(emptyList<LaunchItem>(), matchApps(apps, "xyz"))
    }

    @Test fun tippfehler() {
        val all = apps + app("Chrome") + app("Calculator") + app("Twitter") + app("Über mich")
        fun of(q: String) = matchApps(all, q).map { it.label }
        assertEquals(listOf("Chrome"), of("chrmoe"))
        assertEquals(listOf("Chrome"), of("crome"))
        assertEquals(listOf("Chrome"), of("chrmo"))
        assertEquals(listOf("Calculator"), of("calculater"))
        assertEquals(listOf("Firefox"), of("firfeox"))
        assertEquals(listOf("Google Maps"), of("googel"))
        assertEquals(listOf("Über mich"), of("uber"))
        // andere Wörter bleiben Fragen an den Agent
        for (q in listOf("wetter", "hallo", "xyz", "mas", "chrmoe bitte")) assertEquals(q, emptyList<String>(), of(q))
    }

    @Test fun stichworteZuletzt() {
        val all = apps + LaunchItem.Terminal
        assertEquals(listOf("Terminal"), matchApps(all, "bash").map { it.label })
    }

    @Test fun gleicheNamenBekommenZusatz() {
        val a = LaunchItem.AndroidApp("Notizen", "com.samsung.notes", "A", Group.Other)
        val b = LaunchItem.AndroidApp("notizen ", "org.example.notes", "A", Group.Other)
        val linux = LaunchItem.LinuxApp(art.faeartz.kittylauncher.linux.DesktopEntry("org.gnome.Notes", "Notizen", "x", null, emptyList(), false))
        val solo = app("Chrome")
        val work = solo.copy(user = 10, profile = "work")
        assertEquals(mapOf<LaunchItem, String>(work to "work"), duplicateHints(listOf(solo, work)))
        assertEquals(listOf(work), matchApps(listOf(solo, work), "work"))
        assertEquals("a:p.Chrome/A@10", work.key)
        val hints = duplicateHints(listOf(a, b, linux, solo))
        assertEquals("com.samsung.notes", hints[a])
        assertEquals("org.example.notes", hints[b])
        // die Linux-App hat schon ihren Marker und ist auf ihrer Seite allein
        assertEquals(null, hints[linux])
        assertEquals(null, hints[solo])
    }

    /** "thunar" + Enter öffnete die Thunar-Einstellungen statt Thunar. */
    @Test fun genauerBefehlZuerst() {
        fun linux(id: String, name: String, exec: String) =
            LaunchItem.LinuxApp(art.faeartz.kittylauncher.linux.DesktopEntry(id, name, exec, null, emptyList(), false))
        val all = listOf(
            linux("thunar-bulk-rename", "Massenumbenennen", "thunar --bulk-rename %F"),
            linux("thunar", "Dateimanager Thunar", "thunar %U"),
            linux("thunar-settings", "Thunar Einstellungen", "thunar-settings"),
            linux("org.kde.dolphin", "Dolphin", "dolphin %u"),
        )
        assertEquals("Dateimanager Thunar", matchApps(all, "thunar").first().label)
        assertEquals("Dolphin", matchApps(all, "dolphin").first().label)
        assertEquals("Thunar Einstellungen", matchApps(all, "thunar-settings").first().label)
    }

    @Test fun eigeneEinstellungenVorAndroids() {
        val all = apps + app("Einstellungen") + LaunchItem.Settings
        for (q in listOf("einstellungen", "einst", "settings", "kittylauncher"))
            assertEquals(q, "kittylauncher Settings", matchApps(all, q).first().label)
        assertEquals("Einstellungen", matchApps(all, "einstellungen")[1].label)
        // Kurze Eingaben bleiben, wie sie sind
        assertEquals("Einstellungen", matchApps(all, "ei").first().label)
    }

    @Test fun eigeneDateienVorAndroids() {
        val all = apps + app("Eigene Dateien") + app("Dateien") + LaunchItem.Files + LaunchItem.Settings
        assertEquals("kittylauncher Files", matchApps(all, "dateien").first().label)
        assertEquals("kittylauncher Settings", matchApps(all, "kittylauncher").first().label)
    }
}
