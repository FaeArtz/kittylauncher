package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArrangeTest {
    private fun p(id: String, page: Int, col: Int, row: Int, w: Int, h: Int) = Placement(id, "asset:x.owl", page, col, row, w, h)
    private fun List<Placement>.at(id: String) = first { it.instance == id }.let { listOf(it.page, it.col, it.row) }

    @Test fun freieStelle() {
        val a = p("a", 1, 0, 0, 2, 2)
        val b = p("b", 1, 2, 0, 2, 2)
        val r = Arrange.drop(listOf(a, b), a.copy(row = 3), 4, 6)!!
        assertEquals(listOf(1, 0, 3), r.at("a"))
        assertEquals("b bleibt liegen", b, r[1])
    }

    @Test fun gleichGrosseTauschen() {
        val a = p("a", 1, 0, 0, 2, 2)
        val b = p("b", 1, 2, 4, 2, 2)
        val r = Arrange.drop(listOf(a, b), a.copy(col = 2, row = 4), 4, 6)!!
        assertEquals(listOf(1, 0, 0), r.at("b"))
    }

    @Test fun eineZeileTieferSchiebtDieAndere() {
        val a = p("a", 1, 0, 0, 4, 2)
        val b = p("b", 1, 0, 2, 4, 2)
        val r = Arrange.drop(listOf(a, b), a.copy(row = 1), 4, 5)!!
        assertEquals(listOf(1, 0, 3), r.at("b"))
        assertNull("in vier Zeilen ist kein Platz", Arrange.drop(listOf(a, b), a.copy(row = 1), 4, 4))
    }

    @Test fun mehrereWeichenOhneUeberlappen() {
        val all = listOf(p("a", 1, 0, 0, 4, 2), p("b", 1, 0, 2, 2, 2), p("c", 1, 2, 2, 2, 2), p("d", 1, 0, 4, 1, 1))
        val r = Arrange.drop(all, all[0].copy(row = 2), 4, 6)!!
        assertEquals(all.map { it.instance }, r.map { it.instance })
        for (x in r) for (y in r) if (x !== y) assertEquals("$x $y", false, x.overlaps(y))
    }

    @Test fun andereSeite() {
        val a = p("a", 1, 0, 0, 2, 2)
        val b = p("b", 2, 0, 0, 2, 2)
        val r = Arrange.drop(listOf(a, b), a.copy(page = 2), 4, 6)!!
        assertEquals(listOf(2, 0, 0), r.at("a"))
        assertEquals("b bleibt auf seiner Seite", 2, r.at("b")[0])
        assertNull("volle Seite", Arrange.drop(listOf(a, b), a.copy(page = 2), 2, 2))
    }

    @Test fun ausserhalbGehtNicht() {
        val a = p("a", 1, 0, 0, 2, 2)
        assertNull(Arrange.drop(listOf(a), a.copy(col = 3), 4, 6))
        assertNull(Arrange.drop(listOf(a), a.copy(row = -1), 4, 6))
        assertNull(Arrange.drop(listOf(a), a.copy(w = 0), 4, 6))
    }

    @Test fun ersteSeiteIstErlaubt() {
        val a = p("a", 1, 0, 0, 2, 2)
        assertEquals(listOf(0, 0, 0), Arrange.drop(listOf(a), a.copy(page = 0), 4, 3)!!.at("a"))
    }

    @Test fun zuruecklegen() {
        val a = p("a", 1, 0, 0, 2, 2)
        assertEquals(a, Arrange.putBack(emptyList(), a, 4, 6))
        val b = p("b", 1, 0, 0, 2, 2)
        assertEquals("daneben", listOf(1, 2, 0), listOf(Arrange.putBack(listOf(b), a, 4, 6)).at("a"))
        assertEquals("Seite voll", 2, Arrange.putBack(listOf(p("b", 1, 0, 0, 4, 6)), a, 4, 6).page)
    }

    @Test fun amRandZiehen() {
        val a = p("a", 1, 1, 1, 2, 2)
        assertEquals(p("a", 1, 1, 1, 3, 2), Arrange.stretch(a, Side.RIGHT, 5, 4, 6))
        assertEquals(p("a", 1, 1, 1, 1, 2), Arrange.stretch(a, Side.RIGHT, -5, 4, 6))
        // Links und oben bleibt der Rand gegenüber stehen
        assertEquals(p("a", 1, 0, 1, 3, 2), Arrange.stretch(a, Side.LEFT, -5, 4, 6))
        assertEquals(p("a", 1, 2, 1, 1, 2), Arrange.stretch(a, Side.LEFT, 5, 4, 6))
        assertEquals(p("a", 1, 1, 0, 2, 3), Arrange.stretch(a, Side.TOP, -1, 4, 6))
        assertEquals(p("a", 1, 1, 1, 2, 5), Arrange.stretch(a, Side.BOTTOM, 9, 4, 6))
        assertEquals(a, Arrange.stretch(a, Side.BOTTOM, 0, 4, 6))
    }

    @Test fun ganzeSeite() {
        val a = p("a", 1, 0, 0, 2, 2)
        val b = p("b", 1, 2, 0, 2, 2)
        val c = p("c", 2, 0, 0, 1, 1)
        assertEquals("allein bleibt sie auf ihrer Seite", c.copy(full = true), Arrange.whole(listOf(a, b, c), c))
        val whole = Arrange.whole(listOf(a, b, c), a)
        assertEquals("sonst die naechste leere", a.copy(page = 3, full = true), whole)
        assertNull("dort landet nichts mehr", Arrange.drop(listOf(whole, b), b.copy(page = 3, row = 4), 4, 6))
        assertEquals(whole, Placement.from(whole.json()))
        assertEquals(false, a.json().has("full"))
    }
}
