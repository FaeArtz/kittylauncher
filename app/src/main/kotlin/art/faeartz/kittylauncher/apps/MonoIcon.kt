package art.faeartz.kittylauncher.apps

import kotlin.math.abs

/** Macht aus einem bunten Icon eine Schablone: weiß, wo das Zeichen ist, durchsichtig, wo die Fläche dahinter ist. */
object MonoIcon {
    private fun light(c: Int) = ((c shr 16 and 255) * 54 + (c shr 8 and 255) * 183 + (c and 255) * 19) / 256
    private fun alpha(c: Int) = c ushr 24

    /**
     * Icon mit Fläche dahinter: übrig bleibt, was sich von ihr abhebt. [rim]: die Fläche ist ein fertig gemaltes Kästchen
     * oder ein Kreis, dessen Kante und Schatten nicht zum Zeichen gehören.
     */
    fun mask(px: IntArray, w: Int, h: Int, rim: Boolean = false): IntArray {
        // Die Fläche verrät ein Ring kurz vor dem Rand; ist er durchsichtig, hat das Icon keine
        val ring = ArrayList<Int>()
        val (ix, iy) = w / 8 to h / 8
        for (x in w / 4..w * 3 / 4) { ring += px[iy * w + x]; ring += px[(h - 1 - iy) * w + x] }
        for (y in h / 4..h * 3 / 4) { ring += px[y * w + ix]; ring += px[y * w + w - 1 - ix] }
        val solid = ring.filter { alpha(it) > 200 }
        if (solid.size < ring.size * 0.6) return shape(px)
        fun median(of: (Int) -> Int) = solid.map(of).sorted()[solid.size / 2]
        val r = median { it shr 16 and 255 }; val g = median { it shr 8 and 255 }; val b = median { it and 255 }
        fun away(c: Int) = maxOf(abs((c shr 16 and 255) - r), abs((c shr 8 and 255) - g), abs((c and 255) - b))
        // Ein Bild bis zum Rand (Spiele, Fotos) hat keine Fläche: ganz lassen, nur in Helligkeiten
        if (solid.count { away(it) > 60 } > solid.size * 0.35) return shape(px)
        val far = px.filter { alpha(it) > 200 }.maxOfOrNull(::away) ?: 0
        // Alles in einer Farbe: dann ist der Ring keine Fläche, sondern der Rahmen eines Linien-Icons
        if (far < 24) return shape(px)
        val most = far.coerceAtLeast(40)
        // Kleine Abweichungen sind Verläufe in der Fläche, die zählen nicht zum Zeichen
        val inside = if (rim) inside(px, w, h, w / 12) else null
        return IntArray(px.size) { i -> if (inside?.get(i) == false) white(0) else white(((away(px[i]) - most * 0.18f) / (most * 0.5f) * alpha(px[i])).toInt()) }
    }

    /** Wo im Umkreis von [d] Bildpunkten alles deckt. */
    private fun inside(px: IntArray, w: Int, h: Int, d: Int): BooleanArray {
        fun all(n: Int, at: (Int) -> Boolean) = BooleanArray(n) { i -> i >= d && i < n - d && (i - d..i + d).all(at) }
        val rows = Array(h) { y -> all(w) { x -> alpha(px[y * w + x]) > 200 } }
        val cols = Array(w) { x -> all(h) { y -> rows[y][x] } }
        return BooleanArray(px.size) { cols[it % w][it / w] }
    }

    /**
     * Frei stehendes Zeichen: der Umriss bleibt, innen zählt die Helligkeit. Der Ton, der am meisten Platz einnimmt, wird
     * der kräftige, egal ob er dunkel oder hell war; einfarbige Zeichen sind überall gleich kräftig.
     */
    fun shape(px: IntArray): IntArray {
        val tones = px.filter { alpha(it) > 200 }.map(::light).sorted()
        if (tones.isEmpty()) return IntArray(px.size) { white(alpha(px[it])) }
        val lo = tones[tones.size / 50]; val hi = tones[tones.size - 1 - tones.size / 50]
        if (hi - lo < 40) return IntArray(px.size) { white(alpha(px[it])) }
        val dark = tones[tones.size / 2] - lo < hi - tones[tones.size / 2]
        return IntArray(px.size) { i ->
            val t = ((light(px[i]) - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f)
            white((alpha(px[i]) * (0.3f + 0.7f * if (dark) 1 - t else t)).toInt())
        }
    }

    /** Anteil der Fläche, der deckt. */
    fun cover(px: IntArray): Float = px.count { alpha(it) > 128 } / px.size.toFloat()

    /** Der sichtbare Teil als links, oben, rechts, unten (die letzten beiden ausschließlich); null, wenn nichts zu sehen ist. */
    fun bounds(px: IntArray, w: Int, h: Int): IntArray? {
        var l = w; var t = h; var r = 0; var b = 0
        for (y in 0 until h) for (x in 0 until w) if (alpha(px[y * w + x]) > 60) { if (x < l) l = x; if (x >= r) r = x + 1; if (y < t) t = y; b = y + 1 }
        return if (r > l) intArrayOf(l, t, r, b) else null
    }

    private fun white(a: Int) = a.coerceIn(0, 255) shl 24 or 0xffffff
}
