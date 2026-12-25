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

    @Test fun stichworteZuletzt() {
        val all = apps + LaunchItem.Terminal
        assertEquals(listOf("Terminal"), matchApps(all, "bash").map { it.label })
    }
}
