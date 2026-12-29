package art.faeartz.kittylauncher.icons

import art.faeartz.kittylauncher.apps.Group

/** Die drei eingebauten Pixel-Sätze. [id] steht in den Einstellungen, wo sonst der Paketname eines Icon-Packs steht. */
enum class PixelStyle(val id: String, val label: String, val about: String) {
    PLAIN("pixel:plain", "pixel", "simple shapes in one color"),
    SHADED("pixel:shaded", "pixel, shaded", "with light, shadow and an outline"),
    CAT("pixel:cat", "pixel cats", "every app sits on a little cat head");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** Ein kleines quadratisches Bild, ein Eintrag je Kästchen (ARGB). */
class PixelPicture(val size: Int, val px: IntArray) { operator fun get(x: Int, y: Int) = px[y * size + x] }

/** Zeichnet die Pixel-Icons. Ohne Android, damit es ohne Handy zu testen ist. */
object PixelArt {
    const val GRID = 12
    private const val SIZE = 18
    const val LILAC = 0xffcbb8ff.toInt()
    private const val LIGHT = 0xfff1eaff.toInt()
    private const val SHADOW = 0xff8f78d6.toInt()
    private const val PINK = 0xffff9ecb.toInt()
    private const val DARK = 0xff241c38.toInt()

    /** Liest `pixel-icons.txt`: Name, dann zwölf Zeilen mit `#` und `.`; kaputte Einträge fallen weg. */
    fun parse(text: String): Map<String, BooleanArray> {
        val out = LinkedHashMap<String, BooleanArray>()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var i = 0
        fun row(s: String) = s.length == GRID && s.all { it == '#' || it == '.' }
        while (i < lines.size) {
            val name = lines[i++]
            if (row(name)) continue
            val rows = lines.drop(i).take(GRID).takeWhile(::row)
            i += rows.size
            if (rows.size == GRID) out[name] = BooleanArray(GRID * GRID) { rows[it / GRID][it % GRID] == '#' }
        }
        return out
    }

    /** Ein Symbol im gewählten Stil. [group] färbt im Katzen-Stil die Ohren, so erkennt man die Art der App. */
    fun draw(glyph: BooleanArray, style: PixelStyle, group: Group = Group.Other): PixelPicture = when (style) {
        PixelStyle.PLAIN -> canvas(14) { set -> each { x, y -> if (glyph[y * GRID + x]) set(x + 1, y + 1, LILAC) } }
        PixelStyle.SHADED -> shaded(glyph)
        PixelStyle.CAT -> cat(group) { x, y -> if (glyph[y * GRID + x]) DARK else 0 }
    }

    /** Das verkleinerte Icon der App ([colors], 12x12) im gewählten Stil; einfarbig geht nur über [glyphOf]. */
    fun drawColors(colors: IntArray, style: PixelStyle, group: Group): PixelPicture =
        if (style == PixelStyle.CAT) cat(group) { x, y -> colors[y * GRID + x] }
        else canvas(14) { set ->
            each { x, y -> if (colors[y * GRID + x] != 0) for ((dx, dy) in AROUND) set(x + 1 + dx, y + 1 + dy, DARK) }
            each { x, y -> colors[y * GRID + x].let { if (it != 0) set(x + 1, y + 1, it) } }
        }

    private fun shaded(g: BooleanArray): PixelPicture {
        fun on(x: Int, y: Int) = x in 0 until GRID && y in 0 until GRID && g[y * GRID + x]
        // Was von außen erreichbar ist, bleibt frei; Löcher im Symbol leuchten rosa
        val outside = HashSet<Int>()
        val todo = ArrayDeque(listOf(-1 to -1))
        while (todo.isNotEmpty()) {
            val (x, y) = todo.removeLast()
            if (x !in -1..GRID || y !in -1..GRID || on(x, y) || !outside.add((y + 1) * 100 + x + 1)) continue
            for ((dx, dy) in AROUND) todo += x + dx to y + dy
        }
        return canvas(14) { set ->
            each { x, y -> if (on(x, y)) for ((dx, dy) in AROUND) set(x + 1 + dx, y + 1 + dy, DARK) }
            each { x, y ->
                if (on(x, y)) set(x + 1, y + 1, if (!on(x, y + 1)) SHADOW else if (!on(x, y - 1)) LIGHT else LILAC)
                else if ((y + 1) * 100 + x + 1 !in outside) set(x + 1, y + 1, PINK)
            }
        }
    }

    private fun cat(group: Group, inner: (Int, Int) -> Int): PixelPicture {
        val ears = EARS[group] ?: PINK
        // Das Bild in die Mitte des Gesichts rücken, unter die Ohren
        val rows = (0 until GRID).filter { y -> (0 until GRID).any { x -> inner(x, y) != 0 } }
        val down = if (rows.isEmpty()) 4 else 10 - (rows.first() + rows.last()) / 2
        return canvas(SIZE) { set ->
            for (y in 3 until SIZE) for (x in 0 until SIZE) {
                val corner = (x == 0 || x == SIZE - 1) && (y <= 4 || y >= SIZE - 2) || (x == 1 || x == SIZE - 2) && y == SIZE - 1
                if (!corner) set(x, y, if (y == SIZE - 1 || y == SIZE - 2 && (x == 1 || x == SIZE - 2)) SHADOW else if (y == 3) LIGHT else LILAC)
            }
            for (side in 0..1) {
                fun at(x: Int) = if (side == 0) x else SIZE - 1 - x
                for (y in 0..3) for (x in (2 - y).coerceAtLeast(1)..2 + y) set(at(x), y, LILAC)
                set(at(2), 1, ears); set(at(2), 2, ears); set(at(3), 2, ears)
                set(at(1), 14, ears)
            }
            each { x, y -> inner(x, y).let { if (it != 0) set(x + 3, y + down, it) } }
        }
    }

    /**
     * Verkleinert ein Icon auf 12x12. Je Kästchen gewinnt die häufigste Farbe, nicht der Durchschnitt: so bleiben
     * Kanten scharf und Farben sauber. Durchsichtig bleibt durchsichtig (0).
     */
    fun shrink(px: IntArray, w: Int, h: Int): IntArray = IntArray(GRID * GRID) { i ->
        val seen = HashMap<Int, IntArray>()
        var clear = 0; var all = 0
        cell(i, w, h) { p ->
            val c = px[p]; all++
            if (c ushr 24 < 128) clear++ else seen.getOrPut(c shr 4 and 0x0f0f0f) { IntArray(4) }.let {
                it[0]++; it[1] += c shr 16 and 255; it[2] += c shr 8 and 255; it[3] += c and 255
            }
        }
        val best = seen.values.maxByOrNull { it[0] }
        if (best == null || clear * 2 > all) 0
        else 0xff000000.toInt() or (best[1] / best[0] shl 16) or (best[2] / best[0] shl 8) or best[3] / best[0]
    }

    /** Macht aus einer Schablone (nur die Deckkraft zählt) ein Symbol; null, wenn in 12x12 nichts Erkennbares bleibt. */
    fun glyphOf(mask: IntArray, w: Int, h: Int): BooleanArray? {
        val g = BooleanArray(GRID * GRID) { i ->
            var sum = 0; var all = 0
            cell(i, w, h) { p -> sum += mask[p] ushr 24; all++ }
            all > 0 && sum > all * 115
        }
        return g.takeIf { it.count { on -> on } in 14..115 }
    }

    private inline fun cell(i: Int, w: Int, h: Int, use: (Int) -> Unit) {
        val x = i % GRID; val y = i / GRID
        for (py in y * h / GRID until (y + 1) * h / GRID) for (px in x * w / GRID until (x + 1) * w / GRID) use(py * w + px)
    }

    private inline fun each(use: (Int, Int) -> Unit) { for (y in 0 until GRID) for (x in 0 until GRID) use(x, y) }

    private fun canvas(size: Int, paint: ((Int, Int, Int) -> Unit) -> Unit): PixelPicture {
        val px = IntArray(size * size)
        paint { x, y, c -> if (x in 0 until size && y in 0 until size) px[y * size + x] = c }
        return PixelPicture(size, px)
    }

    private val AROUND = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    private val EARS = mapOf(
        Group.Games to 0xff8be08f.toInt(), Group.Media to 0xffffb37a.toInt(), Group.Money to 0xffffd866.toInt(),
        Group.Internet to 0xff7cc7ff.toInt(), Group.Navigation to 0xff7cc7ff.toInt(), Group.Health to 0xffff7a8a.toInt(),
        Group.Development to 0xff6fe0d2.toInt(), Group.Ai to 0xffd58bff.toInt(),
    )
}
