package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette

/** Womit man malt: eine Farbe, leer, oder zurück zur Vorlage. */
private sealed interface Brush {
    data class Ink(val argb: Int) : Brush
    data object Erase : Brush
    data object Template : Brush
}

private enum class Target(label: String) { FUR("fur"), SECOND("second color"), EYES("eyes"), INK("paint");

    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
}

/** Muster und Farben wählen, darunter jede Haltung Pixel für Pixel übermalen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookEditor(cat: Cat, onChange: (CatLook) -> Unit) {
    // Beim Ziehen nur hier ändern, gespeichert wird am Ende des Strichs
    var look by remember { mutableStateOf(cat.look) }
    val undo = remember { mutableStateListOf<CatLook>() }
    var pose by remember { mutableStateOf(Pose.AWAKE) }
    var target by remember { mutableStateOf(Target.FUR) }
    var ink by remember { mutableIntStateOf(0xFFFF7AD9.toInt()) }
    var brush by remember { mutableStateOf<Brush>(Brush.Ink(0xFFFF7AD9.toInt())) }

    fun remember(before: CatLook) {
        undo += before
        if (undo.size > 50) undo.removeAt(0)
    }
    fun set(next: CatLook) {
        if (next == look) return
        remember(look)
        look = next
        onChange(next)
    }

    Title(cat.name)
    Choice(Pose.entries, pose, { it.label }) { pose = it }

    // ---------- Leinwand ----------
    val currentBrush by rememberUpdatedState(brush)
    val currentPose by rememberUpdatedState(pose)
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(Sprites.W.toFloat() / Sprites.H).border(1.dp, Palette.selection)
            .semantics { contentDescription = tr("canvas, {}", pose.label) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val before = look
                    var last = down.position
                    paintLine(look, currentPose, last, last, size.width, currentBrush)?.let { look = it }
                    down.consume()
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        look = paintLine(look, currentPose, last, change.position, size.width, currentBrush) ?: look
                        last = change.position
                        change.consume()
                    }
                    if (look != before) { remember(before); onChange(look) }
                }
            },
    ) {
        val k = size.width / Sprites.W
        val px = Sprites.render(look, pose)
        for (y in 0 until Sprites.H) for (x in 0 until Sprites.W) {
            val c = px[y * Sprites.W + x]
            val at = Offset(x * k, y * k)
            if (c != 0) drawRect(Color(c), at, Size(k + 0.5f, k + 0.5f))
            else if ((x + y) % 2 == 0) drawRect(Palette.surface, at, Size(k, k))
        }
        for (x in 1 until Sprites.W) drawLine(Palette.background.copy(alpha = 0.35f), Offset(x * k, 0f), Offset(x * k, size.height))
        for (y in 1 until Sprites.H) drawLine(Palette.background.copy(alpha = 0.35f), Offset(0f, y * k), Offset(size.width, y * k))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Pick(tr("draw"), brush is Brush.Ink) { brush = Brush.Ink(ink); target = Target.INK }
        Pick(tr("erase"), brush == Brush.Erase) { brush = Brush.Erase }
        Pick(tr("template"), brush == Brush.Template) { brush = Brush.Template }
        Pick(tr("undo"), false, undo.isNotEmpty()) { undo.removeLastOrNullCompat()?.let { look = it; onChange(it) } }
    }

    // So sieht es in Bewegung aus
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        PixelCat(look, pose, Modifier.size(110.dp, 90.dp))
        Spacer(Modifier.width(16.dp))
        if (pose != Pose.SLEEP) Pick(if (look.blinks) tr("[x] blinks") else tr("[ ] blinks"), look.blinks) { set(look.copy(blinks = !look.blinks)) }
    }

    // ---------- Farben ----------
    Section(tr("color"))
    Choice(Target.entries, target, { it.label }) { target = it; if (it == Target.INK) brush = Brush.Ink(ink) }
    val color = when (target) { Target.FUR -> look.fur; Target.SECOND -> look.second; Target.EYES -> look.eyes; Target.INK -> ink }
    fun choose(c: Int, live: Boolean) {
        val next = when (target) {
            Target.FUR -> look.copy(fur = c)
            Target.SECOND -> look.copy(second = c)
            Target.EYES -> look.copy(eyes = c)
            Target.INK -> { ink = c; brush = Brush.Ink(c); return }
        }
        if (live) look = next else set(next)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (c in SWATCHES) {
            Box(Modifier.size(36.dp).background(Color(c), RoundedCornerShape(6.dp))
                .border(if (c == color) 2.dp else 1.dp, if (c == color) Palette.pink else Palette.selection, RoundedCornerShape(6.dp))
                .semantics { contentDescription = tr("color #%06x").format(c and 0xffffff) }
                .clickable { choose(c, live = false) })
        }
    }
    var dragStart by remember { mutableStateOf<CatLook?>(null) }
    Hsv(target, color, onLive = { c -> if (dragStart == null) dragStart = look; choose(c, live = true) }) {
        dragStart?.let { if (it != look) { remember(it); onChange(look) } }
        dragStart = null
    }

    Section(tr("pattern"))
    Choice(Pattern.entries, look.pattern, { it.label }) { set(look.copy(pattern = it)) }

    if (look.paint[pose] != null) {
        OutlineButton(tr("clear drawing ({})", pose.label), Palette.dim) { set(look.copy(paint = look.paint - pose)) }
    }
}

/** Alle Pixel zwischen zwei Punkten, damit schnelle Striche keine Lücken haben; null = nichts geändert. */
private fun paintLine(look: CatLook, pose: Pose, from: Offset, to: Offset, width: Int, brush: Brush): CatLook? {
    if (width <= 0) return null
    val k = width.toFloat() / Sprites.W
    val px = look.paint[pose].orEmpty().toMutableMap()
    val steps = (maxOf(kotlin.math.abs(to.x - from.x), kotlin.math.abs(to.y - from.y)) / (k / 2)).toInt() + 1
    for (i in 0..steps) {
        val p = from + (to - from) * (i.toFloat() / steps)
        if (p.x < 0 || p.y < 0) continue
        val x = (p.x / k).toInt()
        val y = (p.y / k).toInt()
        if (x >= Sprites.W || y >= Sprites.H) continue
        val at = y * Sprites.W + x
        when (brush) {
            is Brush.Ink -> px[at] = brush.argb
            Brush.Erase -> px[at] = 0
            Brush.Template -> px.remove(at)
        }
    }
    if (px == look.paint[pose].orEmpty()) return null
    return look.copy(paint = if (px.isEmpty()) look.paint - pose else look.paint + (pose to px))
}

/** SnapshotStateList.removeLast() ist mit neuem compileSdk auf altem Android ein Absturz. */
private fun <T> MutableList<T>.removeLastOrNullCompat(): T? = if (isEmpty()) null else removeAt(lastIndex)

/** Ton, Sättigung, Helligkeit. Der Ton bleibt gemerkt, auch wenn die Farbe grau oder schwarz wird. */
@Composable
private fun Hsv(target: Any, color: Int, onLive: (Int) -> Unit, onDone: () -> Unit) {
    var hsv by remember(target) { mutableStateOf(toHsv(color)) }
    if (android.graphics.Color.HSVToColor(hsv) != color) hsv = toHsv(color)
    val max = floatArrayOf(360f, 1f, 1f)
    listOf(tr("hue"), tr("saturation"), tr("brightness")).forEachIndexed { i, label ->
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(label, color = Palette.dim, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.width(84.dp))
            Slider(hsv[i], { v ->
                hsv = hsv.copyOf().also { it[i] = v }
                onLive(android.graphics.Color.HSVToColor(hsv))
            }, Modifier.weight(1f), valueRange = 0f..max[i], onValueChangeFinished = onDone,
                colors = SliderDefaults.colors(thumbColor = Color(color), activeTrackColor = Palette.violet, inactiveTrackColor = Palette.surfaceHigh))
        }
    }
}

private fun toHsv(c: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(c, it) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(all: List<T>, now: T, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { all.forEach { v -> Pick(label(v), v == now) { onPick(v) } } }
}

@Composable
private fun Pick(label: String, on: Boolean, enabled: Boolean = true, onTap: () -> Unit) {
    Text(label, color = if (on) Palette.pink else if (enabled) Palette.foreground else Palette.dim, fontFamily = Mono, fontSize = 14.sp,
        modifier = Modifier.clickable(enabled = enabled, onClick = onTap).padding(vertical = 10.dp))
}

/** Fellfarben zuerst, dann die Lila-, Pink- und Augentöne. */
private val SWATCHES = listOf(
    0xFF2C243A, 0xFF55556A, 0xFF787887, 0xFFB9B4C4, 0xFFF5EAE0, 0xFFEBDCCD, 0xFFD9A066, 0xFFE08C50, 0xFFA8562E, 0xFF6E504B,
    0xFFB48CFF, 0xFF8A63D2, 0xFFFF7AD9, 0xFFFF5CA8, 0xFF7FD6E8, 0xFF7FB4FF, 0xFF8CDC8C, 0xFFFFC85A,
).map { it.toInt() }
