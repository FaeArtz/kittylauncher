package art.faeartz.kittylauncher.terminal

import art.faeartz.kittylauncher.Native

/** Besitzt ein natives Session-Handle; [close] genau einmal. */
class TerminalSession private constructor(private var handle: Long) {
    val alive get() = handle != 0L

    fun write(bytes: ByteArray) { if (alive) Native.termWrite(handle, bytes) }
    fun resize(rows: Int, cols: Int) { if (alive) Native.termResize(handle, rows, cols) }
    fun scroll(lines: Int) { if (alive) Native.termScroll(handle, lines) }
    fun generation(): Long = if (alive) Native.termGeneration(handle) else 0
    /** Name des Programms, das gerade die Tastatur hat. */
    fun program(): String? = if (alive) Native.termProgram(handle) else null
    fun snapshot(): Snapshot? = if (alive) Native.termSnapshot(handle)?.let(::Snapshot) else null

    fun close() {
        val h = handle
        handle = 0
        if (h != 0L) Native.termClose(h)
    }

    companion object {
        fun start(argv: List<String>, env: Map<String, String>, cwd: String, rows: Int, cols: Int): TerminalSession? {
            val h = Native.termStart(argv.toTypedArray(), env.map { (k, v) -> "$k=$v" }.toTypedArray(), cwd, rows, cols)
            return if (h != 0L) TerminalSession(h) else null
        }
    }
}
