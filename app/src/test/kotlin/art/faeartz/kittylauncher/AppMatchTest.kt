package art.faeartz.kittylauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class AppMatchTest {
    private fun app(label: String) = AppEntry(label, "p.$label", "A")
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
        assertEquals(emptyList<AppEntry>(), matchApps(apps, "xyz"))
    }
}
