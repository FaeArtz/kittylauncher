package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import org.json.JSONArray
import org.json.JSONObject

/** Ein Knoten aus der Engine (siehe native/crates/kitty-owl/src/wire.rs): t = Typ, p = Eigenschaften, h = Handler, c = Kinder. */
class OwlNode(val j: JSONObject) {
    val type: String get() = j.optString("t")
    val props: JSONObject = j.optJSONObject("p") ?: JSONObject()
    val children: List<OwlNode> by lazy { j.optJSONArray("c")?.let { a -> (0 until a.length()).map { OwlNode(a.getJSONObject(it)) } } ?: emptyList() }
    val key: String? get() = if (j.has("k")) j.optString("k") else null

    fun has(name: String) = props.has(name) && !props.isNull(name)
    fun handler(name: String): Int? = j.optJSONObject("h")?.takeIf { it.has(name) }?.optInt(name)
    fun num(name: String): Double? = if (has(name)) OwlValues.num(props.opt(name)) else null
    fun str(name: String): String? = if (has(name)) OwlValues.text(props.opt(name)) else null
    fun bool(name: String): Boolean = has(name) && OwlValues.truthy(props.opt(name))
    fun color(name: String): Color? = if (has(name)) OwlValues.color(props.opt(name)) else null
}

/** Werte aus dem JSON lesen, mit den Regeln der Sprache (null zeigt "…", Text-Zahlen gelten). */
object OwlValues {
    fun num(v: Any?): Double? = when (v) {
        is Number -> v.toDouble()
        is String -> v.trim().removeSuffix("%").trim().toDoubleOrNull()
        is Boolean -> if (v) 1.0 else 0.0
        else -> null
    }

    fun truthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        else -> true
    }

    /** Wie Value::text(): null → "…", ganze Zahlen ohne ".0", Text ohne Zeilenumbrüche am Ende. */
    fun text(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "…"
        is String -> v.trimEnd().trimStart('\n', '\r')
        // Double, Integer oder BigDecimal, je nach JSON-Bibliothek: ganze Zahlen ohne ".0"
        is Number -> v.toDouble().let { d -> if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString() }
        is JSONArray -> (0 until v.length()).joinToString(", ", "[", "]") { text(v.opt(it)) }
        else -> v.toString()
    }

    fun color(v: Any?): Color? = when (v) {
        is JSONObject -> if (v.has("\$c")) Color(v.getLong("\$c").toInt()) else null
        is String -> when {
            v.startsWith("#") -> hex(v)
            OwlTheme.colors.containsKey(v) -> Color(OwlTheme.argb(v))
            else -> null
        }
        else -> null
    }

    fun hex(s: String): Color? {
        val h = s.removePrefix("#")
        val argb = when (h.length) {
            3 -> h.map { "$it$it" }.joinToString("").toLongOrNull(16)?.or(0xff000000)
            6 -> h.toLongOrNull(16)?.or(0xff000000)
            8 -> h.toLongOrNull(16)?.let { (it and 0xff) shl 24 or (it ushr 8) }
            else -> null
        } ?: return null
        return Color(argb.toInt())
    }

    /** Ein Verlauf als Hintergrund; Koordinaten 0..1 der Fläche. */
    fun brush(v: Any?, w: Float, h: Float): Brush? {
        val g = (v as? JSONObject)?.optJSONObject("\$g") ?: return color(v)?.let { SolidColor(it) }
        val colors = g.getJSONArray("colors").let { a -> (0 until a.length()).map { Color(a.getLong(it).toInt()) } }
        val c = g.getJSONArray("coords").let { a -> (0 until a.length()).map { a.getDouble(it).toFloat() } }
        return if (g.optBoolean("radial")) {
            Brush.radialGradient(colors, Offset(c[0] * w, c[1] * h), (c[2] * maxOf(w, h)).coerceAtLeast(1f))
        } else {
            Brush.linearGradient(colors, Offset(c[0] * w, c[1] * h), Offset(c[2] * w, c[3] * h))
        }
    }

    /** `padding: 8`, `[h, v]` oder `[l, t, r, b]`. */
    fun padding(v: Any?): PaddingValues? = when (v) {
        is Number -> PaddingValues(v.toFloat().dp)
        is JSONArray -> when (v.length()) {
            2 -> PaddingValues(horizontal = v.optDouble(0).toFloat().dp, vertical = v.optDouble(1).toFloat().dp)
            4 -> PaddingValues(v.optDouble(0).toFloat().dp, v.optDouble(1).toFloat().dp, v.optDouble(2).toFloat().dp, v.optDouble(3).toFloat().dp)
            else -> null
        }
        else -> null
    }
}

/** Alles, was ein Knoten zum Zeichnen braucht: wohin Taps gehen und wie Canvases zeichnen. */
class OwlContext(
    val fire: (handler: Int, args: JSONObject) -> Unit,
    val draw: suspend (canvas: Int, w: Float, h: Float, seen: Long) -> Drawn?,
    /** Zählt hoch, wenn ein animierter Canvas neu zeichnen soll. */
    val frame: State<Long>,
    /** Zählt jeden neuen Baum der Engine. */
    val renders: State<Long>,
    /** `every frame`: jedes Bild kommt schon als neuer Baum, [frame] käme dann doppelt. */
    val framed: () -> Boolean,
    val images: OwlImages,
    /** Ist die Seite mit der Kachel gerade zu sehen? */
    val visible: State<Boolean>,
    /** `web("back")` und Co. für die Browser dieses Widgets. */
    val web: kotlinx.coroutines.flow.Flow<String>,
    /** Darf das Widget (noch) ins Netz? */
    val net: () -> Boolean,
    /** Sekunden seit dem Start, wie `time`. */
    val seconds: () -> Float,
    /** Fehler, den die Kachel zeigen soll. */
    val problem: (String) -> Unit,
    /**
     * Kachel-Menü. Ein langer Druck öffnet es auch dort, wo das Widget ein onTap hat, aber kein eigenes
     * onLongPress: sonst schluckt das Tippen den langen Druck, und man kann die Kachel nie verschieben.
     */
    val menu: () -> Unit = {},
    /** Langer Druck, den das Widget selbst nutzt: läuft beim Loslassen, wer weiterzieht, verschiebt die Kachel. */
    val hold: (() -> Unit) -> Unit = { it() },
)

@Composable
fun OwlTree(root: OwlNode, ctx: OwlContext, modifier: Modifier = Modifier) {
    // Das Widget selbst: padding und background der Kachel, darin die Knoten untereinander
    val pad = OwlValues.padding(root.props.opt("padding")) ?: PaddingValues(12.dp)
    var m = modifier.fillMaxSize()
    root.handler("onTap")?.let { h ->
        m = m.pointerInput(h) { detectTapGestures(onLongPress = { ctx.menu() }) { o -> ctx.fire(h, tapArgs(o, density, size)) } }
    }
    if (root.has("background")) m = m.background(root, 0f)
    Column(m.padding(pad), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        root.children.forEach { Node(it, ctx, NodeScope.Column(this)) }
    }
}

private fun tapArgs(o: Offset, density: Float, size: androidx.compose.ui.unit.IntSize) = JSONObject().put("x", (o.x / density).toDouble()).put("y", (o.y / density).toDouble())
    .put("width", (size.width / density).toDouble()).put("height", (size.height / density).toDouble())

/** In welchem Layout ein Knoten steht: weight geht nur in Row/Column. */
sealed interface NodeScope {
    class Column(val s: ColumnScope) : NodeScope
    class Row(val s: RowScope) : NodeScope
    data object Other : NodeScope
}

/** Farbe oder Verlauf; Verläufe in Bruchteilen der Fläche, wie upstream. */
private fun Modifier.background(n: OwlNode, radius: Float): Modifier {
    val v = n.props.opt("background")
    OwlValues.color(v)?.let { return background(it, RoundedCornerShape(radius.dp)) }
    return drawBehind {
        OwlValues.brush(v, size.width, size.height)?.let { drawRoundRect(it, cornerRadius = CornerRadius(radius.dp.toPx())) }
    }
}

/** Die Eigenschaften, die jeder Knoten nimmt: Größe, Abstand, Rahmen, Hintergrund, Transformationen, Taps. */
@Composable
private fun common(n: OwlNode, ctx: OwlContext, scope: NodeScope, defaultFill: Boolean = false): Modifier {
    var m: Modifier = Modifier
    n.num("weight")?.let { w ->
        if (w > 0) m = when (scope) {
            is NodeScope.Column -> with(scope.s) { m.weight(w.toFloat()) }
            is NodeScope.Row -> with(scope.s) { m.weight(w.toFloat()) }
            NodeScope.Other -> m
        }
    }
    when (val f = n.props.opt("fill")) {
        true, "true" -> m = m.fillMaxSize()
        "width" -> m = m.fillMaxWidth()
        "height" -> m = m.fillMaxHeight()
        else -> if (defaultFill && !n.has("width") && !n.has("size") && f == null) m = m.fillMaxWidth()
    }
    n.num("size")?.let { m = m.size(it.toFloat().dp) }
    n.num("width")?.let { m = m.width(it.toFloat().dp) }
    n.num("height")?.let { m = m.height(it.toFloat().dp) }
    (n.props.opt("offset") as? JSONArray)?.let { o ->
        val x = o.optDouble(0, 0.0).toFloat()
        val y = o.optDouble(1, 0.0).toFloat()
        m = m.offset(x.dp, y.dp)
    }
    n.num("opacity")?.let { m = m.alpha(it.toFloat().coerceIn(0f, 1f)) }
    n.num("rotation")?.let { m = m.rotate(it.toFloat()) }
    n.num("scale")?.let { m = m.scale(it.toFloat()) }
    val radius = n.num("radius")?.toFloat() ?: if (n.has("border")) 4f else 0f
    if (n.bool("clip")) m = m.clip(RoundedCornerShape(radius.dp))
    if (n.has("background")) m = m.background(n, radius)
    n.num("border")?.let { b ->
        if (b > 0) m = m.border(b.toFloat().dp, n.color("borderColor") ?: Color(OwlTheme.argb("border")), RoundedCornerShape(radius.dp))
    }
    val tap = n.handler("onTap")
    val long = n.handler("onLongPress")
    if (tap != null || long != null) {
        val density = LocalDensity.current.density
        m = m.pointerInput(tap, long) {
            detectTapGestures(
                onTap = tap?.let { h -> { o: Offset -> ctx.fire(h, tapArgs(o, density, size)) } },
                onLongPress = long?.let { h -> { o: Offset -> ctx.hold { ctx.fire(h, tapArgs(o, density, size)) } } } ?: { _ -> ctx.menu() },
            )
        }
    }
    val drag = n.handler("onDrag")
    val dragEnd = n.handler("onDragEnd")
    if (drag != null || dragEnd != null) {
        val density = LocalDensity.current.density
        m = m.pointerInput(drag, dragEnd) {
            detectDragGestures(onDragEnd = { dragEnd?.let { ctx.fire(it, JSONObject()) } }) { change, d ->
                if (drag != null) ctx.fire(drag, JSONObject().put("dx", (d.x / density).toDouble()).put("dy", (d.y / density).toDouble())
                    .put("x", (change.position.x / density).toDouble()).put("y", (change.position.y / density).toDouble()))
            }
        }
    }
    OwlValues.padding(n.props.opt("padding"))?.let { m = m.padding(it) }
    return m
}

/** Größe für Knoten, die selbst keinen Inhalt haben, der sie aufspannt. */
private fun Modifier.sized(n: OwlNode, height: Dp): Modifier {
    val wide = if (listOf("size", "width", "fill").none { n.has(it) }) fillMaxWidth() else this
    return if (listOf("size", "height", "weight", "fill").none { n.has(it) }) wide.height(height) else wide
}

private fun hAlign(s: String?): Alignment.Horizontal = when (s) {
    "center" -> Alignment.CenterHorizontally
    "end" -> Alignment.End
    else -> Alignment.Start
}

private fun vAlign(s: String?): Alignment.Vertical = when (s) {
    "center" -> Alignment.CenterVertically
    "bottom", "end" -> Alignment.Bottom
    else -> Alignment.Top
}

private fun boxAlign(s: String?): Alignment = when (s) {
    "center" -> Alignment.Center
    "top" -> Alignment.TopCenter
    "bottom" -> Alignment.BottomCenter
    "start" -> Alignment.CenterStart
    "end" -> Alignment.CenterEnd
    "topEnd" -> Alignment.TopEnd
    "bottomStart" -> Alignment.BottomStart
    "bottomEnd" -> Alignment.BottomEnd
    else -> Alignment.TopStart
}

private fun arrangement(justify: String?, gap: Dp): Arrangement.Horizontal = when (justify) {
    "center" -> Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
    "end" -> Arrangement.spacedBy(gap, Alignment.End)
    "spaceBetween" -> Arrangement.SpaceBetween
    "spaceAround" -> Arrangement.SpaceAround
    "spaceEvenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(gap)
}

private fun vArrangement(justify: String?, gap: Dp): Arrangement.Vertical = when (justify) {
    "center" -> Arrangement.spacedBy(gap, Alignment.CenterVertically)
    "end" -> Arrangement.spacedBy(gap, Alignment.Bottom)
    "spaceBetween" -> Arrangement.SpaceBetween
    "spaceAround" -> Arrangement.SpaceAround
    "spaceEvenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(gap)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Node(n: OwlNode, ctx: OwlContext, scope: NodeScope) {
    if (n.has("visible") && !n.bool("visible")) return
    key(n.key) {
        when (n.type) {
            "Column" -> {
                var m = common(n, ctx, scope)
                if (n.bool("scroll") || n.bool("lazy")) m = m.verticalScroll(rememberScrollState(), reverseScrolling = n.bool("reverse"))
                Column(m, verticalArrangement = vArrangement(n.str("justify"), (n.num("gap") ?: 4.0).toFloat().dp), horizontalAlignment = hAlign(n.str("align"))) {
                    n.children.forEach { Node(it, ctx, NodeScope.Column(this)) }
                }
            }
            "Row" -> {
                var m = common(n, ctx, scope)
                if (n.bool("scroll")) m = m.horizontalScroll(rememberScrollState())
                val gap = (n.num("gap") ?: 8.0).toFloat().dp
                if (n.bool("wrap")) {
                    FlowRow(m, horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                        n.children.forEach { Node(it, ctx, NodeScope.Other) }
                    }
                } else {
                    Row(m, horizontalArrangement = arrangement(n.str("justify"), gap), verticalAlignment = vAlign(n.str("align"))) {
                        n.children.forEach { Node(it, ctx, NodeScope.Row(this)) }
                    }
                }
            }
            "Flow" -> {
                val gap = (n.num("gap") ?: 8.0).toFloat().dp
                FlowRow(common(n, ctx, scope), horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                    n.children.forEach { Node(it, ctx, NodeScope.Other) }
                }
            }
            "Box" -> Box(common(n, ctx, scope), contentAlignment = boxAlign(n.str("align"))) {
                n.children.forEach { Node(it, ctx, NodeScope.Other) }
            }
            "Grid" -> {
                val cols = (n.num("columns") ?: 2.0).toInt().coerceIn(1, 12)
                val gap = (n.num("gap") ?: 6.0).toFloat().dp
                Column(common(n, ctx, scope, defaultFill = true), verticalArrangement = Arrangement.spacedBy(gap)) {
                    n.children.chunked(cols).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { c -> Box(Modifier.weight(1f)) { Node(c, ctx, NodeScope.Other) } }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            "Text" -> OwlText(n, ctx, scope)
            "Button" -> {
                val c = n.color("color") ?: Palette.lilac
                val m = common(n, ctx, scope).border(1.dp, c.copy(alpha = 0.6f), RoundedCornerShape((n.num("radius") ?: 4.0).toFloat().dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                Box(m, contentAlignment = Alignment.Center) {
                    Text(n.str("text") ?: "", color = c, fontFamily = Mono, fontSize = 13.sp, maxLines = 1)
                }
            }
            "Progress" -> {
                val max = n.num("max") ?: 100.0
                val v = (if (max == 0.0) 0.0 else (n.num("value") ?: 0.0) / max).toFloat().coerceIn(0f, 1f)
                val c = n.color("color") ?: Palette.lilac
                val track = n.color("track") ?: Palette.surfaceHigh
                var m = common(n, ctx, scope)
                if (!n.has("height") && !n.has("size")) m = m.height(8.dp)
                if (!n.has("width") && !n.has("size") && !n.has("weight")) m = m.fillMaxWidth()
                Canvas(m) {
                    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                    drawRoundRect(track, cornerRadius = r)
                    drawRoundRect(c, size = size.copy(width = size.width * v), cornerRadius = r)
                }
            }
            "Ring" -> {
                val v = ((n.num("value") ?: 0.0) / (n.num("max") ?: 1.0).let { if (it == 0.0) 1.0 else it }).toFloat().coerceIn(0f, 1f)
                val c = n.color("color") ?: Palette.lilac
                val track = n.color("track") ?: Palette.surfaceHigh
                val thick = (n.num("thickness") ?: 6.0).toFloat()
                val start = (n.num("start") ?: 0.0).toFloat()
                val sweep = (n.num("sweep") ?: 360.0).toFloat()
                var m = common(n, ctx, scope)
                if (!n.has("size") && !n.has("width") && !n.has("height")) m = m.size(64.dp)
                Canvas(m) {
                    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(thick.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    val inset = thick.dp.toPx() / 2
                    val tl = Offset(inset, inset)
                    val sz = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset)
                    drawArc(track, start - 90, sweep, false, tl, sz, style = stroke)
                    if (v > 0) drawArc(c, start - 90, sweep * v, false, tl, sz, style = stroke)
                }
            }
            "Sparkline" -> {
                val values = (n.props.opt("values") as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { OwlValues.num(a.opt(it)) } } ?: emptyList()
                val c = n.color("color") ?: Palette.lilac
                val lo = n.num("min") ?: 0.0
                val hi = n.num("max") ?: (values.maxOrNull() ?: 1.0).coerceAtLeast(lo + 1e-9)
                val area = n.props.opt("area")
                val thick = (n.num("thickness") ?: 2.0).toFloat()
                var m = common(n, ctx, scope)
                if (!n.has("height") && !n.has("size")) m = m.height(48.dp)
                if (!n.has("width") && !n.has("size") && !n.has("weight")) m = m.fillMaxWidth()
                Canvas(m) {
                    if (values.size < 2) return@Canvas
                    val step = size.width / (values.size - 1)
                    fun y(v: Double) = (size.height - ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) * size.height)
                    val p = androidx.compose.ui.graphics.Path().apply {
                        values.forEachIndexed { i, v -> if (i == 0) moveTo(0f, y(v)) else lineTo(i * step, y(v)) }
                    }
                    if (OwlValues.truthy(area)) {
                        val fillC = OwlValues.color(area) ?: c.copy(alpha = 0.25f)
                        val a = androidx.compose.ui.graphics.Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                        drawPath(a, fillC)
                    }
                    drawPath(p, c, style = androidx.compose.ui.graphics.drawscope.Stroke(thick.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
            }
            "Spacer" -> {
                var m = common(n, ctx, scope)
                if (!n.has("size") && !n.has("width") && !n.has("height") && !n.has("weight")) m = m.size(8.dp)
                Spacer(m)
            }
            "Slider" -> {
                val lo = (n.num("min") ?: 0.0).toFloat()
                val hi = (n.num("max") ?: 100.0).toFloat().coerceAtLeast(lo + 0.001f)
                val step = n.num("step")?.toFloat()
                var v by remember(n.num("value")) { mutableFloatStateOf((n.num("value") ?: 0.0).toFloat().coerceIn(lo, hi)) }
                val c = n.color("color") ?: Palette.lilac
                val h = n.handler("onChange")
                val live = n.bool("live")
                Slider(
                    v, { x -> v = x; if (live && h != null) ctx.fire(h, JSONObject().put("value", x.toDouble())) },
                    common(n, ctx, scope, defaultFill = true), valueRange = lo..hi,
                    steps = step?.let { (((hi - lo) / it).toInt() - 1).coerceIn(0, 1000) } ?: 0,
                    onValueChangeFinished = { if (!live && h != null) ctx.fire(h, JSONObject().put("value", v.toDouble())) },
                    colors = SliderDefaults.colors(thumbColor = c, activeTrackColor = c, inactiveTrackColor = n.color("track") ?: Palette.surfaceHigh),
                )
            }
            "Input" -> OwlInput(n, ctx, scope)
            "Image" -> {
                var m = common(n, ctx, scope)
                if (listOf("size", "width", "height", "fill", "weight").none { n.has(it) }) m = m.size(32.dp)
                val shown = if (n.has("src")) ctx.images.get(n.str("src").orEmpty()) else null
                if (shown == null) Box(m)
                else androidx.compose.foundation.Image(shown, n.str("label"), m,
                    contentScale = when (n.str("fit")) {
                        "cover" -> androidx.compose.ui.layout.ContentScale.Crop
                        "fill" -> androidx.compose.ui.layout.ContentScale.FillBounds
                        else -> androidx.compose.ui.layout.ContentScale.Fit
                    },
                    colorFilter = n.color("tint")?.let { androidx.compose.ui.graphics.ColorFilter.tint(it) })
            }
            "Shader" -> OwlShader(n, ctx, common(n, ctx, scope).sized(n, 120.dp))
            "Browser" -> OwlBrowser(n, ctx, common(n, ctx, scope).sized(n, 240.dp))
            "Canvas" -> OwlCanvas(n, ctx, common(n, ctx, scope).sized(n, 120.dp))
            "Popup" -> if (n.bool("visible")) {
                val dismiss = n.handler("onDismiss")
                Popup(onDismissRequest = { dismiss?.let { ctx.fire(it, JSONObject()) } }, offset = IntOffset(0, 0)) {
                    Column(
                        Modifier.background(Palette.surface, RoundedCornerShape(6.dp)).border(1.dp, Palette.selection, RoundedCornerShape(6.dp)).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy((n.num("gap") ?: 4.0).toFloat().dp),
                    ) { n.children.forEach { Node(it, ctx, NodeScope.Column(this)) } }
                }
            }
            else -> Text(tr("{} comes later", n.type), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = common(n, ctx, scope))
        }
    }
}

@Composable
private fun OwlText(n: OwlNode, ctx: OwlContext, scope: NodeScope) {
    val style = n.str("style")
    val (size, weight, color) = when (style) {
        "huge" -> Triple(40.0, FontWeight.Light, Palette.foreground)
        "title" -> Triple(20.0, FontWeight.SemiBold, Palette.foreground)
        "small" -> Triple(12.0, FontWeight.Normal, Palette.foreground)
        "muted" -> Triple(14.0, FontWeight.Normal, Palette.dim)
        "label" -> Triple(11.0, FontWeight.Medium, Palette.dim)
        else -> Triple(14.0, FontWeight.Normal, Palette.foreground)
    }
    val family = when (n.str("font")) {
        "sans" -> FontFamily.SansSerif
        "serif" -> FontFamily.Serif
        else -> Mono
    }
    val oneLine = style == "huge" || style == "title"
    val text = when (val spans = n.props.opt("spans")) {
        is JSONArray -> (0 until spans.length()).joinToString("") { i ->
            spans.opt(i).let { s -> if (s is JSONObject) OwlValues.text(s.opt("text")) else OwlValues.text(s) }
        }
        else -> n.str("text") ?: ""
    }
    Text(
        text,
        common(n, ctx, scope),
        color = n.color("color") ?: color,
        fontSize = (n.num("fontSize") ?: size).sp,
        fontFamily = family,
        fontWeight = n.num("fontWeight")?.let { FontWeight(it.toInt().coerceIn(100, 900)) } ?: if (n.bool("bold")) FontWeight.Bold else weight,
        fontStyle = if (n.bool("italic")) FontStyle.Italic else FontStyle.Normal,
        letterSpacing = (n.num("letterSpacing") ?: 0.0).sp,
        textAlign = when (n.str("align")) { "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> TextAlign.Start },
        maxLines = n.num("maxLines")?.toInt() ?: if (oneLine) 1 else Int.MAX_VALUE,
        minLines = n.num("minLines")?.toInt() ?: 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun OwlInput(n: OwlNode, ctx: OwlContext, scope: NodeScope) {
    val given = n.str("text")?.takeIf { n.has("text") } ?: ""
    var text by remember { mutableStateOf(given) }
    // Was wir gemeldet haben, kommt etwas später als neuer Wert zurück. Den nicht übernehmen: sonst gehen beim
    // schnellen Tippen die Buchstaben dazwischen verloren
    val sent = remember { ArrayDeque<String>() }
    LaunchedEffect(given) {
        val at = sent.indexOf(given)
        if (at >= 0) repeat(at + 1) { sent.removeFirst() } else { text = given; sent.clear() }
    }
    val change = n.handler("onChange")
    val submit = n.handler("onSubmit")
    val c = n.color("color") ?: Palette.foreground
    val lines = n.num("lines")?.toInt()?.coerceAtLeast(1) ?: 1
    Box(common(n, ctx, scope, defaultFill = true).let { if (n.bool("underline") || !n.has("underline")) it.drawUnderline() else it }.padding(vertical = 4.dp)) {
        if (text.isEmpty()) Text(n.str("placeholder") ?: "", color = Palette.dim, fontFamily = Mono, fontSize = (n.num("fontSize") ?: 14.0).sp)
        BasicTextField(
            text,
            { t -> if (t != text && change != null) sent.addLast(t); text = t; change?.let { ctx.fire(it, JSONObject().put("value", t)) } },
            Modifier.fillMaxWidth(),
            textStyle = TextStyle(color = c, fontFamily = Mono, fontSize = (n.num("fontSize") ?: 14.0).sp),
            singleLine = lines == 1,
            maxLines = lines,
            cursorBrush = SolidColor(Palette.pink),
            visualTransformation = if (n.bool("password")) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = if (submit != null) ImeAction.Send else ImeAction.Default),
            keyboardActions = KeyboardActions(onSend = {
                submit?.let { ctx.fire(it, JSONObject().put("value", text)) }
                if (n.bool("clear")) text = ""
            }),
        )
    }
}

private fun Modifier.drawUnderline(): Modifier = drawBehind {
    val y = size.height - 1.dp.toPx()
    drawLine(Palette.selection, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
}
