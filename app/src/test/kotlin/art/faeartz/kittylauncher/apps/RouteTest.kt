package art.faeartz.kittylauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteTest {
    private val firefox = LaunchItem.AndroidApp("Firefox", "org.mozilla", "A", Group.Internet)

    @Test fun kurzMitTrefferOeffnet() {
        assertEquals(Route.Open(firefox), route("fire", listOf(firefox)))
        assertEquals(Route.Open(firefox), route("firefox öffnen", listOf(firefox)))
    }

    @Test fun saetzeUndFragenGehenAnDenAgent() {
        assertEquals(Route.Ask("schreib mir ein backup-skript"), route("  schreib mir ein backup-skript ", listOf(firefox)))
        assertEquals(Route.Ask("firefox?"), route("firefox?", listOf(firefox)))
        assertEquals(Route.Ask("htop"), route("htop", emptyList()))
    }

    @Test fun rechnungenWerdenKopiert() {
        assertEquals(Route.Copy("84"), route("12*7", emptyList()))
        // heißt eine App genau so, geht sie vor
        val app = LaunchItem.AndroidApp("1+1", "org.one", "A", Group.Other)
        assertEquals(Route.Open(app), route("1+1", listOf(app)))
    }

    @Test fun leerTutNichts() {
        assertEquals(Route.Nothing, route("   ", listOf(firefox)))
    }

    @Test fun favoriten() {
        val f = (1..7).fold(emptyList<String>()) { acc, i -> Favorites.toggle(acc, "k$i") }
        assertEquals(Favorites.MAX, f.size)
        assertEquals(listOf("k2", "k3", "k4", "k5", "k6"), Favorites.toggle(f, "k1"))
    }
}
