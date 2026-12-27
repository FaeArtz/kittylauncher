package art.faeartz.kittylauncher.terminal

/** Tasten, die nicht einfach Text sind. */
enum class Key { Enter, Backspace, Tab, Esc, Up, Down, Left, Right, Home, End, PageUp, PageDown, Delete, Insert,
    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12;

    companion object { val FUNCTION = F1.ordinal..F12.ordinal }
}

data class Mods(val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false) {
    /** xterm-Modifier-Parameter: 1 + shift + 2·alt + 4·ctrl; 1 heißt "keine". */
    val param: Int get() = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
}

/** Übersetzt Eingaben in Bytes, wie xterm sie schickt. */
object Keys {
    private const val ESC = "\u001b"

    fun text(text: String, mods: Mods = Mods()): ByteArray {
        val sb = StringBuilder()
        for (ch in text) {
            var c = ch
            if (mods.ctrl) {
                c = when (c) {
                    in 'a'..'z', in 'A'..'Z' -> (c.uppercaseChar().code and 0x1f).toChar()
                    ' ', '2', '@' -> 0.toChar()
                    '[', '3' -> 0x1b.toChar()
                    '\\', '4' -> 0x1c.toChar()
                    ']', '5' -> 0x1d.toChar()
                    '^', '6' -> 0x1e.toChar()
                    '_', '7', '-' -> 0x1f.toChar()
                    '?', '8' -> 0x7f.toChar()
                    else -> c
                }
            }
            if (mods.alt) sb.append(ESC)
            sb.append(c)
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private val F_CODES = intArrayOf(15, 17, 18, 19, 20, 21, 23, 24)

    const val WHEEL_UP = 64
    const val WHEEL_DOWN = 65

    /** Mausmeldung wie von xterm; [row]/[col] ab 0. null, wenn die alte Schreibweise die Stelle nicht ausdrücken kann. */
    fun mouse(button: Int, row: Int, col: Int, pressed: Boolean, sgr: Boolean): ByteArray? {
        if (sgr) return "$ESC[<$button;${col + 1};${row + 1}${if (pressed) 'M' else 'm'}".toByteArray()
        if (row > 222 || col > 222) return null
        // Loslassen heißt dort immer Knopf 3
        return byteArrayOf(0x1b, '['.code.toByte(), 'M'.code.toByte(), (32 + if (pressed) button else 3).toByte(), (33 + col).toByte(), (33 + row).toByte())
    }

    fun key(key: Key, mods: Mods = Mods(), appCursor: Boolean = false): ByteArray {
        val m = mods.param
        fun csi(final: Char) = if (m > 1) "$ESC[1;$m$final" else if (appCursor) "${ESC}O$final" else "$ESC[$final"
        fun tilde(n: Int) = if (m > 1) "$ESC[$n;$m~" else "$ESC[$n~"
        val alt = if (mods.alt) ESC else ""
        val s = when (key) {
            Key.Enter -> alt + "\r"
            Key.Backspace -> alt + if (mods.ctrl) "\u0008" else "\u007f"
            Key.Tab -> if (mods.shift) "$ESC[Z" else alt + "\t"
            Key.Esc -> alt + ESC
            Key.Up -> csi('A')
            Key.Down -> csi('B')
            Key.Right -> csi('C')
            Key.Left -> csi('D')
            Key.Home -> csi('H')
            Key.End -> csi('F')
            Key.Insert -> tilde(2)
            Key.Delete -> tilde(3)
            Key.PageUp -> tilde(5)
            Key.PageDown -> tilde(6)
            Key.F1, Key.F2, Key.F3, Key.F4 -> { val c = 'P' + (key.ordinal - Key.F1.ordinal); if (m > 1) "$ESC[1;$m$c" else "${ESC}O$c" }
            // Die Lücken (16, 22) sind geschichtlich
            else -> tilde(F_CODES[key.ordinal - Key.F5.ordinal])
        }
        return s.toByteArray(Charsets.UTF_8)
    }
}
