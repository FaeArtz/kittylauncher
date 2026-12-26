package art.faeartz.kittylauncher.owl

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwlValuesTest {
    @Test fun textWieDieEngine() {
        assertEquals("…", OwlValues.text(JSONObject.NULL))
        assertEquals("…", OwlValues.text(null))
        assertEquals("3", OwlValues.text(3.0))
        assertEquals("2.5", OwlValues.text(2.5))
        assertEquals("  eingerückt", OwlValues.text("\n  eingerückt \n"))
        assertEquals("[1, a]", OwlValues.text(JSONArray("[1.0, \"a\"]")))
    }

    @Test fun zahlenAusText() {
        assertEquals(42.0, OwlValues.num(" 42 % ")!!, 0.0)
        assertNull(OwlValues.num("viel"))
        assertEquals(1.0, OwlValues.num(true)!!, 0.0)
    }

    @Test fun wahrheit() {
        assertFalse(OwlValues.truthy(JSONObject.NULL))
        assertFalse(OwlValues.truthy(0))
        assertFalse(OwlValues.truthy(""))
        assertTrue(OwlValues.truthy("x"))
        assertTrue(OwlValues.truthy(JSONArray()))
    }

    @Test fun farben() {
        // So schickt die Engine Farben: {"$c": argb}
        assertEquals(Color(0xFFB48CFF), OwlValues.color(JSONObject().put("\$c", 0xFFB48CFFL)))
        assertEquals(Color(0xFFFF0080), OwlValues.hex("#ff0080"))
        assertEquals(Color(0xFFFFAA00), OwlValues.hex("#fa0"))
        // #rrggbbaa: Alpha steht hinten
        assertEquals(Color(0x80FF0080), OwlValues.hex("#ff008080"))
        assertEquals(Color(OwlTheme.argb("accent")), OwlValues.color("accent"))
        assertNull(OwlValues.color("keinefarbe"))
    }

    @Test fun abstaende() {
        val one = OwlValues.padding(8)!!
        assertEquals(8.dp, one.calculateTopPadding())
        val two = OwlValues.padding(JSONArray("[4, 2]"))!!
        assertEquals(2.dp, two.calculateTopPadding())
        val four = OwlValues.padding(JSONArray("[1, 2, 3, 4]"))!!
        assertEquals(4.dp, four.calculateBottomPadding())
        assertNull(OwlValues.padding(JSONArray("[1, 2, 3]")))
    }

    @Test fun themaHatAlleNamen() {
        // die Namen, die upstream-Widgets benutzen (kitty-owl eval.rs THEME)
        val names = listOf("accent", "background", "foreground", "muted", "surface", "border", "red", "green", "yellow", "blue",
            "magenta", "cyan", "orange", "purple", "brown", "white", "black", "bright_red", "bright_green", "bright_yellow",
            "bright_blue", "bright_magenta", "bright_cyan", "bright_foreground", "dark_foreground", "lighter_background",
            "dark_background", "selection", "cursor") + (0..15).map { "color$it" }
        for (n in names) assertTrue(n, OwlTheme.colors.containsKey(n))
    }

    @Test fun ruhigeWidgetsSchlafenBisZurVollenSekunde() {
        assertEquals(300, WidgetHost.pause(5_700, quick = false, fastest = 1000))
        assertEquals(1000, WidgetHost.pause(5_000, quick = false, fastest = Long.MAX_VALUE))
        assertEquals(WidgetHost.TICK_MS, WidgetHost.pause(5_700, quick = true, fastest = 60_000))
        assertEquals(WidgetHost.TICK_MS, WidgetHost.pause(5_700, quick = false, fastest = 250))
    }

    @Test fun sekundenUhrLaesstKeineSekundeAus() {
        // Krummer Start, ein Tippen zwischendurch, einmal eine Millisekunde zu früh geweckt
        var last = 0L
        val shown = ArrayList<Long>()
        for (now in listOf(10_700L, 10_950, 11_000, 11_999, 12_000, 12_950, 13_002, 14_001)) {
            if (now - last >= 1000) { shown += now / 1000; last = WidgetHost.counted(now, 1000) }
        }
        assertEquals(listOf(10L, 11, 12, 13, 14), shown)
        assertEquals(10_700, WidgetHost.counted(10_700, 250))
    }
}
