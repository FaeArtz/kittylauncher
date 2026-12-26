package art.faeartz.kittylauncher.keys

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class ShortcutsTest {
    private fun of(code: Int, meta: Boolean = false, alt: Boolean = false, ctrl: Boolean = false, home: Boolean = true) = Shortcuts.of(code, meta, alt, ctrl, home)

    @Test fun superGiltUeberall() {
        assertEquals(ShortcutAction.Terminal, of(KeyEvent.KEYCODE_T, meta = true)?.action)
        assertEquals(ShortcutAction.Apps, of(KeyEvent.KEYCODE_D, meta = true, home = false)?.action)
    }

    @Test fun imTerminalBleibenAltUndZahlenBeimProgramm() {
        assertNull(of(KeyEvent.KEYCODE_D, alt = true, home = false))
        assertNull(of(KeyEvent.KEYCODE_1, meta = true, home = false))
        assertNull(of(KeyEvent.KEYCODE_DPAD_LEFT, meta = true, home = false))
        assertNull(of(KeyEvent.KEYCODE_BUTTON_Y, home = false))
    }

    @Test fun ohneZusatztasteWirdGetippt() {
        assertNull(of(KeyEvent.KEYCODE_T)); assertNull(of(KeyEvent.KEYCODE_T, meta = true, ctrl = true))
    }

    @Test fun favoriten() {
        assertEquals(0, of(KeyEvent.KEYCODE_1, alt = true)?.favorite)
        assertEquals(5, of(KeyEvent.KEYCODE_6, meta = true)?.favorite)
        assertNull(of(KeyEvent.KEYCODE_7, meta = true))
    }

    /** Die Übersicht darf nichts versprechen, was nicht belegt ist. */
    @Test fun jedeAktionIstErreichbar() {
        val codes = 0..300
        for (a in ShortcutAction.entries) {
            assertTrue(a.name, codes.any { of(it, meta = true)?.action == a })
            assertEquals(a.name, a.button != null, codes.any { of(it)?.action == a })
            assertEquals(a.name, a.everywhere, codes.any { of(it, meta = true, home = false)?.action == a })
        }
    }
}
