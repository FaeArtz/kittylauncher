package art.faeartz.kittylauncher.terminal

/** Sicht auf das IntArray aus Native.termSnapshot (Layout: native/crates/kitty-core/src/term.rs). */
class Snapshot(private val data: IntArray) {
    val generation get() = data[0]
    val rows get() = data[1]
    val cols get() = data[2]
    /** -1 = Cursor versteckt. */
    val cursorRow get() = data[3]
    val cursorCol get() = data[4]
    val mode get() = data[5]
    /** -1 solange das Programm läuft. */
    val exitCode get() = data[6]
    val scrolledBack get() = data[7] > 0

    val appCursor get() = mode and M_APP_CURSOR != 0
    val bracketedPaste get() = mode and M_BRACKETED_PASTE != 0

    val mouse get() = mode and M_MOUSE != 0
    val sgrMouse get() = mode and M_SGR_MOUSE != 0
    /** Wischen im Vollbildprogramm ohne Maus wird zu Pfeiltasten (less, man). */
    val scrollsByArrows get() = mode and M_ALT_SCREEN != 0 && mode and M_ALT_SCROLL != 0

    /** Etwas ist markiert; die Zeilen können über oder unter dem Bild liegen. */
    val hasSelection get() = data[8] != NO_SELECTION
    val selStartRow get() = data[8]
    val selStartCol get() = data[9]
    val selEndRow get() = data[10]
    val selEndCol get() = data[11]

    private fun at(row: Int, col: Int) = HEADER + (row * cols + col) * 4
    fun char(row: Int, col: Int) = data[at(row, col)]
    fun fg(row: Int, col: Int) = data[at(row, col) + 1]
    fun bg(row: Int, col: Int) = data[at(row, col) + 2]
    fun flags(row: Int, col: Int) = data[at(row, col) + 3]

    companion object {
        const val HEADER = 12
        const val F_BOLD = 1
        const val F_ITALIC = 2
        const val F_UNDERLINE = 4
        const val F_STRIKE = 8
        const val F_WIDE = 16
        const val F_SPACER = 32
        const val F_SELECTED = 64
        const val M_APP_CURSOR = 1
        const val M_BRACKETED_PASTE = 2
        const val M_ALT_SCREEN = 4
        const val M_MOUSE = 8
        const val M_SGR_MOUSE = 16
        const val M_ALT_SCROLL = 32
        const val NO_SELECTION = Int.MIN_VALUE
    }
}
