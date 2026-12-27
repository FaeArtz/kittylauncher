package art.faeartz.kittylauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class KeysTest {
    private fun s(b: ByteArray) = b.toString(Charsets.UTF_8)

    @Test fun textUndUtf8() {
        assertEquals("ls -la", s(Keys.text("ls -la")))
        assertEquals("miau 🐱", s(Keys.text("miau 🐱")))
    }

    @Test fun strgBuchstaben() {
        assertEquals("\u0003", s(Keys.text("c", Mods(ctrl = true))))
        assertEquals("\u0003", s(Keys.text("C", Mods(ctrl = true))))
        assertEquals("\u0004", s(Keys.text("d", Mods(ctrl = true))))
        assertEquals("\u0000", s(Keys.text(" ", Mods(ctrl = true))))
        assertEquals("\u001b", s(Keys.text("[", Mods(ctrl = true))))
    }

    @Test fun altIstEscPraefix() {
        assertEquals("\u001bb", s(Keys.text("b", Mods(alt = true))))
        assertEquals("\u001b\u007f", s(Keys.key(Key.Backspace, Mods(alt = true))))
    }

    @Test fun pfeileNormalUndAppModus() {
        assertEquals("\u001b[A", s(Keys.key(Key.Up)))
        assertEquals("\u001bOA", s(Keys.key(Key.Up, appCursor = true)))
        assertEquals("\u001b[1;5C", s(Keys.key(Key.Right, Mods(ctrl = true), appCursor = true)))
        assertEquals("\u001b[1;2D", s(Keys.key(Key.Left, Mods(shift = true))))
    }

    @Test fun funktionstasten() {
        assertEquals("\u001bOP", s(Keys.key(Key.F1)))
        assertEquals("\u001bOS", s(Keys.key(Key.F4)))
        assertEquals("\u001b[15~", s(Keys.key(Key.F5)))
        assertEquals("\u001b[21~", s(Keys.key(Key.F10)))
        assertEquals("\u001b[24~", s(Keys.key(Key.F12)))
        assertEquals("\u001b[1;2P", s(Keys.key(Key.F1, Mods(shift = true))))
        assertEquals("\u001b[17;5~", s(Keys.key(Key.F6, Mods(ctrl = true))))
    }

    @Test fun maus() {
        assertEquals("\u001b[<0;5;3M", s(Keys.mouse(0, 2, 4, pressed = true, sgr = true)!!))
        assertEquals("\u001b[<0;5;3m", s(Keys.mouse(0, 2, 4, pressed = false, sgr = true)!!))
        assertEquals("\u001b[M %#", s(Keys.mouse(0, 2, 4, pressed = true, sgr = false)!!))
        assertEquals("\u001b[M#%#", s(Keys.mouse(0, 2, 4, pressed = false, sgr = false)!!))
        assertEquals(null, Keys.mouse(0, 300, 4, pressed = true, sgr = false))
    }

    @Test fun sondertasten() {
        assertEquals("\r", s(Keys.key(Key.Enter)))
        assertEquals("\u007f", s(Keys.key(Key.Backspace)))
        assertEquals("\u001b[Z", s(Keys.key(Key.Tab, Mods(shift = true))))
        assertEquals("\u001b[3~", s(Keys.key(Key.Delete)))
        assertEquals("\u001b[5;5~", s(Keys.key(Key.PageUp, Mods(ctrl = true))))
    }
}
