package art.faeartz.kittylauncher.wayland

/**
 * Tastaturen schicken ein Wort oft als wachsenden Entwurf ("h", "ha", "hal"…), den sie beliebig
 * umschreiben dürfen. Linux sieht nur Tasten: also nur den Unterschied zum letzten Stand schicken,
 * so viele Rückschritte wie nötig, dann den neuen Rest. Gezählt in Zeichen (Codepoints), nicht in
 * UTF-16-Einheiten, damit ein Emoji ein Rückschritt ist.
 */
object Composing {
    data class Step(val backspaces: Int, val insert: String)

    fun diff(old: String, new: String): Step {
        val a = old.codePoints().toArray()
        val b = new.codePoints().toArray()
        var same = 0
        while (same < a.size && same < b.size && a[same] == b[same]) same++
        val rest = String(b, same, b.size - same)
        return Step(a.size - same, rest)
    }
}
