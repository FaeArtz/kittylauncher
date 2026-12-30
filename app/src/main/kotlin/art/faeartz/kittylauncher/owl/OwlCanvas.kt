package art.faeartz.kittylauncher.owl

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import art.faeartz.kittylauncher.ui.Palette
import org.json.JSONArray
import org.json.JSONObject

/** Ein Canvas: die Engine liefert für seine Größe die Zeichenbefehle (Runtime::draw), hier werden sie gemalt. */
@Composable
fun OwlCanvas(n: OwlNode, ctx: OwlContext, modifier: Modifier) {
    val id = n.num("\$canvas")?.toInt() ?: return
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(Size.Zero) }
    var drawing by remember { mutableStateOf<Drawing?>(null) }
    // Außerhalb der Composition gelesen: ein Bild soll nur neu malen, nicht die Kachel neu aufbauen
    LaunchedEffect(id, size, ctx) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        var mark = 0L
        var moving by mutableStateOf(false)
        snapshotFlow { ctx.renders.value to if (moving && !ctx.framed()) ctx.frame.value else 0L }.collect {
            val d = ctx.draw(id, size.width / density, size.height / density, mark)
            moving = d?.moving == true
            if (d == null) { drawing = null; mark = 0 } else if (d.drawing != null) { drawing = d.drawing; mark = d.mark }
        }
    }
    // Eigene Schicht: bewegt sich ein Canvas, malen die ruhigen daneben nicht mit
    Canvas(modifier.graphicsLayer().onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }) {
        drawing?.let { scale(density, density, Offset.Zero) { it.paint(this, CanvasPainter(this, ctx.images)) } }
    }
}

/** Malt die seltenen Befehle, die als JSON kommen, in dp (der DrawScope ist schon auf dp skaliert). Häufige: [Drawing]. */
internal class CanvasPainter(private val d: DrawScope, private val images: OwlImages) {
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun ops(list: JSONArray) {
        for (i in 0 until list.length()) op(list.getJSONObject(i))
    }

    private fun f(a: JSONArray, i: Int, default: Float = 0f): Float = OwlValues.num(a.opt(i))?.toFloat() ?: default

    private fun op(o: JSONObject) {
        val a = o.optJSONArray("a") ?: JSONArray()
        val named = o.optJSONObject("n") ?: JSONObject()
        val children = o.optJSONArray("c")
        when (o.optString("op")) {
            "rect" -> shape(named, filledByDefault = true) { brush, style ->
                val r = OwlValues.num(named.opt("radius"))?.toFloat() ?: 0f
                d.drawRoundRect(brush, Offset(f(a, 0), f(a, 1)), Size(f(a, 2), f(a, 3)), CornerRadius(r), style = style)
            }
            "circle" -> shape(named, filledByDefault = true) { brush, style ->
                d.drawCircle(brush, f(a, 2), Offset(f(a, 0), f(a, 1)), style = style)
            }
            "arc" -> shape(named, filledByDefault = true) { brush, style ->
                val cx = f(a, 0)
                val cy = f(a, 1)
                val r = f(a, 2)
                // 0° oben, im Uhrzeigersinn; Compose zählt ab 3 Uhr
                d.drawArc(brush, f(a, 3) - 90f, f(a, 4), useCenter = style is Fill, topLeft = Offset(cx - r, cy - r), size = Size(2 * r, 2 * r), style = style)
            }
            "line" -> {
                val brush = paint(named.opt("stroke")) ?: paint(named.opt("color")) ?: SolidColor(Palette.foreground)
                d.drawLine(brush, Offset(f(a, 0), f(a, 1)), Offset(f(a, 2), f(a, 3)), strokeWidth(named), cap(named))
            }
            "path" -> {
                val pts = a.optJSONArray(0) ?: return
                val path = Path()
                for (i in 0 until pts.length()) {
                    val (x, y) = when (val p = pts.opt(i)) {
                        is JSONArray -> f(p, 0) to f(p, 1)
                        is JSONObject -> (OwlValues.num(p.opt("x"))?.toFloat() ?: 0f) to (OwlValues.num(p.opt("y"))?.toFloat() ?: 0f)
                        else -> continue
                    }
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                if (OwlValues.truthy(named.opt("closed"))) path.close()
                paint(named.opt("fill"))?.let { d.drawPath(path, it) }
                paint(named.opt("stroke"))?.let { d.drawPath(path, it, style = Stroke(strokeWidth(named), cap = cap(named))) }
            }
            "text" -> text(a, named)
            "translate" -> d.translate(f(a, 0), f(a, 1)) { children?.let { ops(it) } }
            "rotate" -> d.rotate(f(a, 0), Offset(f(a, 1), f(a, 2))) { children?.let { ops(it) } }
            "scale" -> {
                val sx = f(a, 0, 1f)
                val sy = if (a.length() > 1) f(a, 1, sx) else sx
                d.scale(sx, sy, Offset(f(a, 2), f(a, 3))) { children?.let { ops(it) } }
            }
            "clip" -> d.clipRect(f(a, 0), f(a, 1), f(a, 0) + f(a, 2), f(a, 1) + f(a, 3)) { children?.let { ops(it) } }
            "layer" -> {
                val alpha = f(a, 0, 1f).coerceIn(0f, 1f)
                val canvas = d.drawContext.canvas
                canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, d.size), androidx.compose.ui.graphics.Paint().apply { this.alpha = alpha })
                children?.let { ops(it) }
                canvas.restore()
            }
            "image" -> image(a, named)
            "sprite" -> sprite(a, named)
            "tris" -> for (i in 0 until a.length()) triangles(a.getJSONObject(i))
            else -> {}
        }
    }

    /** `image(src, x, y, w, h)`; `radius:` rundet die Ecken (halbe Breite = rund), `fit: cover` schneidet statt zu verzerren. */
    private fun image(a: JSONArray, named: JSONObject) {
        val img = images.get(OwlValues.text(a.opt(0))) ?: return
        val to = androidx.compose.ui.geometry.Rect(Offset(f(a, 1), f(a, 2)), Size(f(a, 3), f(a, 4)))
        if (to.width <= 0 || to.height <= 0) return
        var from = android.graphics.Rect(0, 0, img.width, img.height)
        if (named.optString("fit") == "cover") {
            val s = minOf(img.width / to.width, img.height / to.height)
            val w = (to.width * s).toInt().coerceAtLeast(1)
            val h = (to.height * s).toInt().coerceAtLeast(1)
            from = android.graphics.Rect((img.width - w) / 2, (img.height - h) / 2, (img.width + w) / 2, (img.height + h) / 2)
        }
        val r = OwlValues.num(named.opt("radius"))?.toFloat() ?: 0f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        OwlValues.color(named.opt("color"))?.let { paint.colorFilter = android.graphics.PorterDuffColorFilter(it.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN) }
        val dst = android.graphics.RectF(to.left, to.top, to.right, to.bottom)
        val c = d.drawContext.canvas.nativeCanvas
        if (r <= 0f) { c.drawBitmap(img.asAndroidBitmap(), from, dst, paint); return }
        // Als Füllung statt mit clipPath: der hätte gezackte Kanten
        paint.shader = android.graphics.BitmapShader(img.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setRectToRect(android.graphics.RectF(from), dst, android.graphics.Matrix.ScaleToFit.FILL) })
        }
        c.drawRoundRect(dst, r, r, paint)
    }

    /** `sprite(rows, x, y, pixel)`: ein Buchstabe je Bildpunkt, "." ist leer. Kanten auf ganzen Pixeln, sonst blitzen Fugen. */
    private fun sprite(a: JSONArray, named: JSONObject) {
        val rows = when (val v = a.opt(0)) {
            is JSONArray -> (0 until v.length()).map { OwlValues.text(v.opt(it)) }
            is String -> v.lines().map { it.trim() }.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
            else -> return
        }
        val palette = named.optJSONObject("palette")
        val one = if (palette == null) paint(named.opt("fill")) ?: paint(named.opt("color")) ?: SolidColor(Palette.foreground) else null
        val px = f(a, 3, 1f)
        fun snap(v: Float) = kotlin.math.round(v * d.density) / d.density
        rows.forEachIndexed { j, row ->
            val top = snap(f(a, 2) + j * px)
            val bottom = snap(f(a, 2) + (j + 1) * px)
            var i = 0
            while (i < row.length) {
                var k = i + 1
                while (k < row.length && row[k] == row[i]) k++
                val brush = if (row[i] == '.' || row[i] == ' ') null else one ?: paint(palette?.opt(row[i].toString()))
                if (brush != null) {
                    val left = snap(f(a, 1) + i * px)
                    d.drawRect(brush, Offset(left, top), Size(snap(f(a, 1) + k * px) - left, bottom - top))
                }
                i = k
            }
        }
    }

    /** Fertige Dreiecke einer 3D-Szene (Rust: space3d.rs), schon von hinten nach vorn sortiert. */
    private fun triangles(b: JSONObject) {
        fun bytes(k: String) = java.nio.ByteBuffer.wrap(OwlImages.base64(b.optString(k))).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val xy = bytes("xy").asFloatBuffer().let { FloatArray(it.remaining()).also(it::get) }
        val colors = bytes("argb").asIntBuffer().let { IntArray(it.remaining()).also(it::get) }
        val img = if (b.has("image")) images.get(b.optString("image")) else null
        val uv = if (img != null) bytes("uv").asFloatBuffer().let { FloatArray(it.remaining()).also(it::get) } else null
        val paint = Paint()
        img?.let { paint.shader = it.unitShader() }
        d.drawContext.canvas.nativeCanvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, xy.size, xy, 0, uv, 0, colors, 0, null, 0, 0, paint)
    }

    /** fill/stroke wie upstream: ohne beides füllt `color` oder der Vordergrund. */
    private inline fun shape(named: JSONObject, filledByDefault: Boolean, draw: (Brush, androidx.compose.ui.graphics.drawscope.DrawStyle) -> Unit) {
        val fill = paint(named.opt("fill"))
        val stroke = paint(named.opt("stroke"))
        if (fill != null) draw(fill, Fill)
        if (stroke != null) draw(stroke, Stroke(strokeWidth(named), cap = cap(named)))
        if (fill == null && stroke == null && filledByDefault) draw(paint(named.opt("color")) ?: SolidColor(Palette.foreground), Fill)
    }

    /** Farbe, oder ein Verlauf mit Punkten in Canvas-dp (nicht in Bruchteilen wie bei background). */
    private fun paint(v: Any?): Brush? {
        val g = (v as? JSONObject)?.optJSONObject("\$g")
        if (g != null) {
            val colors = g.getJSONArray("colors").let { c -> (0 until c.length()).map { Color(c.getLong(it).toInt()) } }
            val p = g.getJSONArray("coords").let { c -> (0 until c.length()).map { c.getDouble(it).toFloat() } }
            return if (g.optBoolean("radial")) Brush.radialGradient(colors, Offset(p[0], p[1]), p[2].coerceAtLeast(0.01f))
            else Brush.linearGradient(colors, Offset(p[0], p[1]), Offset(p[2], p[3]))
        }
        return OwlValues.color(v)?.let { SolidColor(it) }
    }

    private fun strokeWidth(named: JSONObject) = OwlValues.num(named.opt("width"))?.toFloat() ?: 1f

    private fun cap(named: JSONObject) = when (named.optString("cap")) {
        "round" -> StrokeCap.Round
        "square" -> StrokeCap.Square
        else -> StrokeCap.Butt
    }

    /** `text(s, x, y)`: y ist die Mitte der Zeile. */
    private fun text(a: JSONArray, named: JSONObject) {
        val s = when (val v = a.opt(0)) {
            is JSONArray -> (0 until v.length()).joinToString("") { i -> v.opt(i).let { p -> if (p is JSONObject) OwlValues.text(p.opt("text")) else OwlValues.text(p) } }
            else -> OwlValues.text(v)
        }
        val size = OwlValues.num(named.opt("size"))?.toFloat() ?: 13f
        textPaint.textSize = size
        textPaint.color = (OwlValues.color(named.opt("color")) ?: Palette.foreground).toArgb()
        textPaint.typeface = Typeface.create(Typeface.MONOSPACE, if (OwlValues.truthy(named.opt("bold"))) Typeface.BOLD else Typeface.NORMAL)
        textPaint.textAlign = when (named.optString("align")) {
            "center" -> Paint.Align.CENTER
            "end" -> Paint.Align.RIGHT
            else -> Paint.Align.LEFT
        }
        val fm = textPaint.fontMetrics
        val baseline = f(a, 2) - (fm.ascent + fm.descent) / 2
        d.drawContext.canvas.nativeCanvas.drawText(s, f(a, 1), baseline, textPaint)
    }
}
