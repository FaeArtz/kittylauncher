package art.faeartz.kittylauncher.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Zeichen aus der Nerd Font (Ordner-Icons, Logos, Powerline-Pfeile), die Androids Schriften nicht kennen.
 * Mitgeliefert ist nur die Symbolschrift, die Buchstaben bleiben die des Handys. Jedes Zeichen darin ist
 * genau ein Geviert (2048 Einheiten) breit.
 */
class NerdSymbols(context: Context, private val cellW: Float, private val cellH: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = typeface(context) }
    private val chars = CharArray(2)

    /** Zeichnet [cp] in die Zelle mit linker oberer Ecke ([x], [y]); [roomy]: die Zelle rechts daneben ist leer. */
    fun draw(canvas: Canvas, cp: Int, x: Float, y: Float, color: Int, roomy: Boolean) {
        paint.color = color
        val n = Character.toChars(cp, chars, 0)
        if (fillsCell(cp)) {
            // Powerline: Kanten müssen an Nachbarzellen anschließen, also auf die Zelle strecken
            paint.textSize = cellH * EM / (LINE_TOP + LINE_BOTTOM)
            paint.textScaleX = cellW / paint.textSize
            canvas.drawText(chars, 0, n, x, y + cellH * LINE_TOP / (LINE_TOP + LINE_BOTTOM), paint)
        } else {
            val size = iconSize(cellW, cellH, roomy)
            paint.textSize = size
            paint.textScaleX = 1f
            canvas.drawText(chars, 0, n, x, y + cellH / 2 + size * EM_CENTER / EM, paint)
        }
    }

    companion object {
        private const val EM = 2048f
        /** Höhe der Powerline-Zeichen über und unter der Grundlinie. */
        private const val LINE_TOP = 1649f
        private const val LINE_BOTTOM = 421f
        /** Mitte des Gevierts über der Grundlinie: (1638 − 410) / 2. */
        private const val EM_CENTER = 614f

        private var loaded: Typeface? = null

        private fun typeface(context: Context): Typeface = loaded
            ?: Typeface.createFromAsset(context.assets, "fonts/SymbolsNerdFontMono-Regular.ttf").also { loaded = it }

        /** Privater Bereich und die Strom-Symbole: dafür hat Android nur Kästchen. */
        fun isSymbol(cp: Int): Boolean = cp in 0xE000..0xF8FF || cp in 0xF0000..0xF1AF0 || cp in 0x23FB..0x23FE || cp == 0x2B58

        fun fillsCell(cp: Int): Boolean = cp in 0xE0B0..0xE0D7

        /** Icons sind quadratisch: neben einer leeren Zelle dürfen sie überstehen, mit etwas Luft zum Text. */
        fun iconSize(cellW: Float, cellH: Float, roomy: Boolean): Float = if (roomy) minOf(cellW * 1.6f, cellH) else cellW
    }
}
