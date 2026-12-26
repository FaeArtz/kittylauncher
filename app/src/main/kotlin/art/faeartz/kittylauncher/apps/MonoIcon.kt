package art.faeartz.kittylauncher.apps

import kotlin.math.abs

/** Macht aus einem bunten Icon eine Schablone: weiß, wo das Zeichen ist, durchsichtig, wo die Fläche dahinter ist. */
object MonoIcon {
    private fun light(c: Int) = ((c shr 16 and 255) * 54 + (c shr 8 and 255) * 183 + (c and 255) * 19) / 256
    private fun alpha(c: Int) = c ushr 24

    fun mask(px: IntArray, w: Int, h: Int): IntArray {
        // Die Fläche verrät ein Ring kurz vor dem Rand; ist er durchsichtig, hat das Icon keine
        val ring = ArrayList<Int>()
        val (ix, iy) = w / 8 to h / 8
        for (x in w / 4..w * 3 / 4) { ring += px[iy * w + x]; ring += px[(h - 1 - iy) * w + x] }
        for (y in h / 4..h * 3 / 4) { ring += px[y * w + ix]; ring += px[y * w + w - 1 - ix] }
        val solid = ring.filter { alpha(it) > 200 }
        // Frei stehendes Zeichen: Umriss behalten, Helles kräftiger
        fun shape() = IntArray(px.size) { i -> white(alpha(px[i]) * (110 + light(px[i]) * 145 / 255) / 255) }
        if (solid.size < ring.size * 0.6) return shape()
        fun median(of: (Int) -> Int) = solid.map(of).sorted()[solid.size / 2]
        val r = median { it shr 16 and 255 }; val g = median { it shr 8 and 255 }; val b = median { it and 255 }
        fun away(c: Int) = maxOf(abs((c shr 16 and 255) - r), abs((c shr 8 and 255) - g), abs((c and 255) - b))
        val far = px.filter { alpha(it) > 200 }.maxOfOrNull(::away) ?: 0
        // Alles in einer Farbe: dann ist der Ring keine Fläche, sondern der Rahmen eines Linien-Icons
        if (far < 24) return shape()
        val most = far.coerceAtLeast(40)
        // Kleine Abweichungen sind Verläufe in der Fläche, die zählen nicht zum Zeichen
        return IntArray(px.size) { i -> white(((away(px[i]) - most * 0.18f) / (most * 0.5f) * alpha(px[i])).toInt()) }
    }

    private fun white(a: Int) = a.coerceIn(0, 255) shl 24 or 0xffffff
}
