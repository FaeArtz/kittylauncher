package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacementTest {
    private fun p(page: Int, col: Int, row: Int, w: Int, h: Int) = Placement("i$page$col$row", "asset:x.owl", page, col, row, w, h)

    @Test fun ueberlappen() {
        val a = p(1, 0, 0, 2, 2)
        assertTrue(a.overlaps(p(1, 1, 1, 2, 2)))
        assertFalse(a.overlaps(p(1, 2, 0, 2, 2)))
        assertFalse(a.overlaps(p(1, 0, 2, 4, 1)))
        assertFalse("andere Seite", a.overlaps(p(2, 0, 0, 2, 2)))
    }

    @Test fun jsonHinUndZurueck() {
        val a = p(3, 1, 2, 2, 1)
        assertEquals(a, Placement.from(a.json()))
    }

    @Test fun rasterZeilen() {
        // 380 dp breit = 95 dp je Zelle; 600 dp hoch = 6 Zeilen
        assertEquals(6, gridRows(380f, 600f))
        assertEquals(1, gridRows(380f, 10f))
    }

    @Test fun katalogTitel() {
        assertEquals("wetter", Catalog.title("// x\nwidget \"wetter\" {\n}", "w.owl"))
        assertEquals("spin", Catalog.title("app \"spin\" { }", "a.owl"))
        assertEquals("datei", Catalog.title("kaputt", "datei.owl"))
    }

    @Test fun verwaisteWerte() {
        val keys = setOf("placements", "values:a", "secret:a", "values:b", "secret:c")
        assertEquals(setOf("b", "c"), WidgetStore.orphans(keys, setOf("a")))
    }
}
