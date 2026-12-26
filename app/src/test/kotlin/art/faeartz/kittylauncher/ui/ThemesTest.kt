package art.faeartz.kittylauncher.ui

import org.junit.Assert.*
import org.junit.Test

class ThemesTest {
    private fun check(t: Theme) {
        fun min(name: String, c: Int, want: Float) =
            assertTrue("${t.id} $name ${Themes.contrast(c, t.background)}", Themes.contrast(c, t.background) >= want)
        min("foreground", t.foreground, 7f); min("accent", t.accent, 6f); min("second", t.second, 6f)
        min("alert", t.alert, 5f); min("third", t.third, 6f); min("dim", t.dim, 3f)
        // aktive Knöpfe: dunkler Text auf Akzent, normaler Text auf Flächen
        assertTrue("${t.id} surface", Themes.contrast(t.foreground, t.surfaceHigh) >= 7f)
        assertEquals(16, t.ansi.size); assertEquals(19, t.terminal().size)
        assertTrue(t.terminal().all { it in 0..0xffffff })
    }

    @Test fun fertigeSindLesbarUndEindeutig() {
        Themes.ready.forEach(::check)
        assertEquals(Themes.ready.size, Themes.ready.map { it.id }.toSet().size)
        assertEquals("finn-term", Themes.ready.first().id)
    }

    @Test fun jederHintergrundWirdLesbar() {
        for (h in 0 until 360 step 15) for (s in listOf(0f, 0.1f, 0.5f, 1f)) for (l in listOf(0.02f, 0.5f, 0.98f))
            check(Themes.fromWallpaper(Themes.hsl(h.toFloat(), s, l), null, null))
    }

    @Test fun wallpaperNimmtVerschiedeneToene() {
        val t = Themes.fromWallpaper(0x3060ff, 0x3366ff, 0xffaa00)
        val a = Themes.hueAndSaturation(t.accent).first; val b = Themes.hueAndSaturation(t.second).first
        assertTrue(Themes.hueDistance(a, 226f) < 12f)
        assertTrue("zweite Farbe ist das Orange: $b", Themes.hueDistance(b, 40f) < 12f)
    }

    @Test fun grauBleibtGrau() {
        val t = Themes.fromWallpaper(0x808080, null, null)
        assertTrue(Themes.hueAndSaturation(t.accent).second < 0.35f)
    }

    @Test fun rotUndGruenBleibenUnterscheidbar() {
        // rosé pine hat als Grün ein Blaugrün, auch das liegt weit genug weg
        for (t in Themes.ready.drop(1)) {
            assertTrue(t.id, Themes.hueDistance(Themes.hueAndSaturation(t.ansi[1]).first, Themes.hueAndSaturation(t.ansi[2]).first) > 90f)
        }
    }

    @Test fun ganzSchwarzBleibtLesbar() {
        for (t in Themes.ready) { check(t.deepBlack()); assertEquals(0, t.deepBlack().background); assertEquals(0, t.deepBlack().terminal()[17]) }
        assertNotEquals("das Original bleibt, wie es ist", 0, Themes.finnTerm.ansi[0])
    }

    @Test fun jedesEigeneThemeIstLesbar() {
        for (h in 0 until 360 step 20) for (s in listOf(0, 30, 100)) check(Recipe(h, (h + 60) % 360, (h + 200) % 360, s).theme())
    }

    @Test fun rezeptHinUndZurueck() {
        val r = Recipe(262, 312, 190, 80)
        assertEquals(r, Recipe.parse(r.toString()))
        for (bad in listOf(null, "", "1,2,3", "1,2,3,x", "360,0,0,0", "0,0,0,101", "-1,0,0,0", "1,2,3,4,5")) assertNull(bad, Recipe.parse(bad))
        for (t in Themes.ready) assertEquals(t.id, Recipe.like(t), Recipe.parse(Recipe.like(t).toString()))
    }
}
