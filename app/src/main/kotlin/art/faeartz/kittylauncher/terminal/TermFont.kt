package art.faeartz.kittylauncher.terminal

/** Schriftgröße im Terminal, in sp. */
object TermFont {
    const val DEFAULT = 13f
    /** Klassische Terminalbreite; darunter starten manche Programme gar nicht. */
    const val WIDE = 80

    /** Zeichnen erst ab 80 Spalten und beenden sich sonst oder zeigen nur "too small". */
    private val NEEDS_WIDE = setOf("btop", "bpytop", "bashtop")

    /** Rahmenlinien, Blöcke, Braille-Diagramme: müssen lückenlos und ohne Überstand aneinander passen. */
    fun fillsCell(cp: Int) = cp in 0x2500..0x259F || cp in 0x2800..0x28FF

    fun clamp(sp: Float) = sp.coerceIn(4f, 40f)
    fun step(sp: Float) = clamp(Math.round(sp * 2) / 2f)

    /** So viele Spalten braucht das Programm einer .desktop-Datei; 0 = egal. */
    fun columnsFor(argv: List<String>): Int = if (argv.firstOrNull()?.substringAfterLast('/') in NEEDS_WIDE) WIDE else 0
}
