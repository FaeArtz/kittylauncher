package art.faeartz.kittylauncher.owl

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import art.faeartz.kittylauncher.ui.Palette
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ein fertiges Bild aus der Widget-Engine: Bytes, die beim Malen der Reihe nach gelesen werden. Aufbau und Nummern
 * stehen in native/crates/kitty-owl/src/paint.rs. Seltenes liegt als JSON darin und geht an [CanvasPainter].
 */
class Drawing(bytes: ByteArray, from: Int) {
    private val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    internal val texts: Array<String>
    private val start: Int
    /** Erst beim Malen gelesen und behalten: dasselbe Bild wird oft mehrmals gemalt. */
    private val rare = HashMap<Int, JSONArray>()

    init {
        b.position(from)
        texts = Array(b.getInt()) { val n = b.getInt(); val s = String(bytes, b.position(), n, Charsets.UTF_8); b.position(b.position() + n); s }
        start = b.position()
    }

    internal fun paint(d: DrawScope, other: CanvasPainter) { b.position(start); list(d, other) }

    private fun f() = b.getFloat()

    private fun list(d: DrawScope, other: CanvasPainter) {
        while (true) when (val op = b.get().toInt()) {
            0 -> return
            1 -> text(d)
            2 -> { val at = Offset(f(), f()); val size = Size(f(), f()); val r = CornerRadius(f()); shape { c, s -> d.drawRoundRect(c, at, size, r, s) } }
            3 -> { val at = Offset(f(), f()); val r = f(); shape { c, s -> d.drawCircle(c, r, at, style = s) } }
            4 -> {
                val x = f(); val y = f(); val r = f(); val from = f(); val sweep = f()
                // 0° oben, im Uhrzeigersinn; Compose zählt ab 3 Uhr
                shape { c, s -> d.drawArc(c, from - 90f, sweep, useCenter = s is Fill, topLeft = Offset(x - r, y - r), size = Size(2 * r, 2 * r), style = s) }
            }
            5 -> {
                val a = Offset(f(), f()); val e = Offset(f(), f()); val w = f(); val cap = cap()
                val plain = b.get().toInt() != 0
                val c = b.getInt()
                d.drawLine(if (plain) Palette.foreground else Color(c), a, e, w, cap)
            }
            6 -> {
                val closed = b.get().toInt() != 0
                val path = Path()
                for (i in 0 until b.getInt()) { val x = f(); val y = f(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                if (closed) path.close()
                shape { c, s -> d.drawPath(path, c, style = s) }
            }
            7 -> { val x = f(); val y = f(); d.translate(x, y) { list(this, other) } }
            8 -> { val a = f(); val at = Offset(f(), f()); d.rotate(a, at) { list(this, other) } }
            9 -> { val x = f(); val y = f(); val at = Offset(f(), f()); d.scale(x, y, at) { list(this, other) } }
            10 -> { val x = f(); val y = f(); val w = f(); val h = f(); d.clipRect(x, y, x + w, y + h) { list(this, other) } }
            11 -> {
                val c = d.drawContext.canvas
                val alpha = f().coerceIn(0f, 1f)
                c.saveLayer(Rect(Offset.Zero, d.size), androidx.compose.ui.graphics.Paint().apply { this.alpha = alpha })
                list(d, other)
                c.restore()
            }
            12 -> { val i = b.getInt(); other.ops(rare.getOrPut(i) { JSONArray(texts[i]) }) }
            else -> error("unknown drawing $op")
        }
    }

    private fun cap() = when (b.get().toInt()) { 1 -> StrokeCap.Round; 2 -> StrokeCap.Square; else -> StrokeCap.Butt }

    private inline fun shape(draw: (Color, DrawStyle) -> Unit) {
        val flags = b.get().toInt()
        if (flags and 1 != 0) draw(Color(b.getInt()), Fill)
        if (flags and 2 != 0) { val c = Color(b.getInt()); val w = f(); draw(c, Stroke(w, cap = cap())) }
        if (flags and 4 != 0) draw(Palette.foreground, Fill)
    }

    /** y ist die Mitte der Zeile. */
    private fun text(d: DrawScope) {
        val flags = b.get().toInt()
        val s = texts[b.getInt()]
        val x = f(); val y = f(); val size = f(); val c = b.getInt()
        val bold = flags and 1 != 0
        // Schrift und Zeilenhöhe nur neu setzen, wenn sie sich ändern: meist hat ein Bild hundertmal dieselbe
        if (ink.textSize != size || inkBold != bold) {
            ink.textSize = size
            ink.typeface = if (bold) BOLD else NORMAL
            inkBold = bold
            ink.getFontMetrics(metrics)
        }
        ink.color = if (flags and 8 != 0) Palette.foreground.toArgb() else c
        ink.textAlign = when (flags shr 1 and 3) { 1 -> Paint.Align.CENTER; 2 -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
        d.drawContext.canvas.nativeCanvas.drawText(s, x, y - (metrics.ascent + metrics.descent) / 2, ink)
    }

    /** Gemalt wird nur auf dem Hauptthread, darum reicht ein Pinsel für alle. */
    private companion object {
        val NORMAL: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        val BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = -1f }
        var inkBold = false
        val metrics = Paint.FontMetrics()
    }
}
