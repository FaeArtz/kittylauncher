package art.faeartz.kittylauncher.wayland

import android.view.KeyEvent

/**
 * Android-Tastencode → Linux-evdev-Code (linux/input-event-codes.h), nach Tastenposition (US-Belegung):
 * Der Compositor wendet das XKB-Layout an. Hardware-Tastaturen liefern den evdev-Code meist direkt
 * als scanCode; die Tabelle ist für alles andere (Bildschirmtastatur-Sondertasten, virtuelle Geräte).
 */
object Evdev {
    const val KEY_ESC = 1
    const val KEY_BACKSPACE = 14
    const val KEY_TAB = 15
    const val KEY_ENTER = 28
    const val KEY_LEFTCTRL = 29
    const val KEY_LEFTSHIFT = 42
    const val KEY_LEFTALT = 56
    const val KEY_UP = 103
    const val KEY_LEFT = 105
    const val KEY_RIGHT = 106
    const val KEY_DOWN = 108
    const val KEY_LEFTMETA = 125

    private val table: Map<Int, Int> = buildMap {
        val letters = "qwertyuiop" to 16
        val home = "asdfghjkl" to 30
        val bottom = "zxcvbnm" to 44
        for ((row, start) in listOf(letters, home, bottom)) {
            row.forEachIndexed { i, c -> put(KeyEvent.KEYCODE_A + (c - 'a'), start + i) }
        }
        put(KeyEvent.KEYCODE_1, 2); put(KeyEvent.KEYCODE_2, 3); put(KeyEvent.KEYCODE_3, 4); put(KeyEvent.KEYCODE_4, 5)
        put(KeyEvent.KEYCODE_5, 6); put(KeyEvent.KEYCODE_6, 7); put(KeyEvent.KEYCODE_7, 8); put(KeyEvent.KEYCODE_8, 9)
        put(KeyEvent.KEYCODE_9, 10); put(KeyEvent.KEYCODE_0, 11)
        put(KeyEvent.KEYCODE_MINUS, 12); put(KeyEvent.KEYCODE_EQUALS, 13)
        put(KeyEvent.KEYCODE_LEFT_BRACKET, 26); put(KeyEvent.KEYCODE_RIGHT_BRACKET, 27)
        put(KeyEvent.KEYCODE_SEMICOLON, 39); put(KeyEvent.KEYCODE_APOSTROPHE, 40); put(KeyEvent.KEYCODE_GRAVE, 41)
        put(KeyEvent.KEYCODE_BACKSLASH, 43); put(KeyEvent.KEYCODE_COMMA, 51); put(KeyEvent.KEYCODE_PERIOD, 52)
        put(KeyEvent.KEYCODE_SLASH, 53); put(KeyEvent.KEYCODE_SPACE, 57)
        put(KeyEvent.KEYCODE_ESCAPE, KEY_ESC); put(KeyEvent.KEYCODE_DEL, KEY_BACKSPACE); put(KeyEvent.KEYCODE_TAB, KEY_TAB)
        put(KeyEvent.KEYCODE_ENTER, KEY_ENTER); put(KeyEvent.KEYCODE_NUMPAD_ENTER, 96)
        put(KeyEvent.KEYCODE_CTRL_LEFT, KEY_LEFTCTRL); put(KeyEvent.KEYCODE_CTRL_RIGHT, 97)
        put(KeyEvent.KEYCODE_SHIFT_LEFT, KEY_LEFTSHIFT); put(KeyEvent.KEYCODE_SHIFT_RIGHT, 54)
        put(KeyEvent.KEYCODE_ALT_LEFT, KEY_LEFTALT); put(KeyEvent.KEYCODE_ALT_RIGHT, 100)
        put(KeyEvent.KEYCODE_META_LEFT, KEY_LEFTMETA); put(KeyEvent.KEYCODE_META_RIGHT, 126)
        put(KeyEvent.KEYCODE_CAPS_LOCK, 58)
        for (i in 0 until 10) put(KeyEvent.KEYCODE_F1 + i, 59 + i)
        put(KeyEvent.KEYCODE_F11, 87); put(KeyEvent.KEYCODE_F12, 88)
        put(KeyEvent.KEYCODE_DPAD_UP, KEY_UP); put(KeyEvent.KEYCODE_DPAD_DOWN, KEY_DOWN)
        put(KeyEvent.KEYCODE_DPAD_LEFT, KEY_LEFT); put(KeyEvent.KEYCODE_DPAD_RIGHT, KEY_RIGHT)
        put(KeyEvent.KEYCODE_MOVE_HOME, 102); put(KeyEvent.KEYCODE_MOVE_END, 107)
        put(KeyEvent.KEYCODE_PAGE_UP, 104); put(KeyEvent.KEYCODE_PAGE_DOWN, 109)
        put(KeyEvent.KEYCODE_INSERT, 110); put(KeyEvent.KEYCODE_FORWARD_DEL, 111)
    }

    fun fromKeyCode(keyCode: Int): Int? = table[keyCode]

    /** Hardware liefert den echten evdev-Code als scanCode; virtuelle Tastaturen 0. */
    fun of(keyCode: Int, scanCode: Int, virtual: Boolean): Int? =
        if (!virtual && scanCode in 1..0x2ff) scanCode else fromKeyCode(keyCode)
}
