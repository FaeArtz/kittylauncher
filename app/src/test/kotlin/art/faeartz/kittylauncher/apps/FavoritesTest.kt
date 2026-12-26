package art.faeartz.kittylauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class FavoritesTest {
    @Test fun `tauscht mit dem sichtbaren nachbarn`() {
        val all = listOf("a", "weg", "b", "c"); val shown = listOf("a", "b", "c")
        assertEquals(listOf("b", "weg", "a", "c"), Favorites.move(all, "a", 1, shown))
        assertEquals(listOf("a", "weg", "c", "b"), Favorites.move(all, "c", -1, shown))
    }

    @Test fun `am rand und bei unbekannten passiert nichts`() {
        val all = listOf("a", "b")
        assertEquals(all, Favorites.move(all, "a", -1, all)); assertEquals(all, Favorites.move(all, "b", 1, all)); assertEquals(all, Favorites.move(all, "x", 1, all))
    }
}
