package art.faeartz.kittylauncher.wayland

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EvdevTest {
    @Test fun buchstabenNachPosition() {
        assertEquals(30, Evdev.fromKeyCode(KeyEvent.KEYCODE_A))
        assertEquals(16, Evdev.fromKeyCode(KeyEvent.KEYCODE_Q))
        assertEquals(44, Evdev.fromKeyCode(KeyEvent.KEYCODE_Z))
        assertEquals(21, Evdev.fromKeyCode(KeyEvent.KEYCODE_Y))
        assertEquals(50, Evdev.fromKeyCode(KeyEvent.KEYCODE_M))
        assertEquals(38, Evdev.fromKeyCode(KeyEvent.KEYCODE_L))
    }

    @Test fun ziffernUndSonder() {
        assertEquals(2, Evdev.fromKeyCode(KeyEvent.KEYCODE_1))
        assertEquals(11, Evdev.fromKeyCode(KeyEvent.KEYCODE_0))
        assertEquals(Evdev.KEY_ENTER, Evdev.fromKeyCode(KeyEvent.KEYCODE_ENTER))
        assertEquals(Evdev.KEY_BACKSPACE, Evdev.fromKeyCode(KeyEvent.KEYCODE_DEL))
        assertEquals(111, Evdev.fromKeyCode(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(59, Evdev.fromKeyCode(KeyEvent.KEYCODE_F1))
        assertEquals(88, Evdev.fromKeyCode(KeyEvent.KEYCODE_F12))
    }

    @Test fun hardwareScanCodeGewinnt() {
        assertEquals(30, Evdev.of(KeyEvent.KEYCODE_Q, scanCode = 30, virtual = false))
        assertEquals(16, Evdev.of(KeyEvent.KEYCODE_Q, scanCode = 30, virtual = true))
        assertEquals(16, Evdev.of(KeyEvent.KEYCODE_Q, scanCode = 0, virtual = false))
        assertNull(Evdev.of(KeyEvent.KEYCODE_VOLUME_UP, scanCode = 0, virtual = true))
    }
}
