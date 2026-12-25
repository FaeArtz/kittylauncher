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

    private fun at(row: Int, col: Int) = HEADER + (row * cols + col) * 4
    fun char(row: Int, col: Int) = data[at(row, col)]
    fun fg(row: Int, col: Int) = data[at(row, col) + 1]
    fun bg(row: Int, col: Int) = data[at(row, col) + 2]
    fun flags(row: Int, col: Int) = data[at(row, col) + 3]

    companion object {
        const val HEADER = 8
        const val F_BOLD = 1
        const val F_ITALIC = 2
        const val F_UNDERLINE = 4
        const val F_STRIKE = 8
        const val F_WIDE = 16
        const val F_SPACER = 32
        const val M_APP_CURSOR = 1
        const val M_BRACKETED_PASTE = 2
    }
}
