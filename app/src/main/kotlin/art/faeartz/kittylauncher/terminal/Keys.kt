package art.faeartz.kittylauncher.terminal

/** Tasten, die nicht einfach Text sind. */
enum class Key { Enter, Backspace, Tab, Esc, Up, Down, Left, Right, Home, End, PageUp, PageDown, Delete, Insert }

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
        }
        return s.toByteArray(Charsets.UTF_8)
    }
}
