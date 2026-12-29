package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Style
import kotlin.math.roundToInt

/** Rand einer Kachel, an dem man zieht. */
enum class Side(label: String) { LEFT("left"), TOP("top"), RIGHT("right"), BOTTOM("bottom");

    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
}

/** Nach dem langen Drücken: Rahmen mit Griffen um die Kachel, darunter das Wichtigste. Alles Weitere steht hinter "more". */
@Composable
fun BoxWithConstraintsScope.TileHandles(app: KittyApp, drag: TileDrag, p: Placement) {
    val g = drag.grids[p.page] ?: return
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var to by remember(p) { mutableStateOf(p) }
    val rows = maxOf(g.rows, p.row + p.h)
    val fits = remember(to) { to == p || Arrange.drop(app.widgets.placements.value, to, GRID_COLS, rows) != null }
    val at = drag.corner(g, to.col, to.row) ?: return
    val color = if (fits) Palette.lilac else Palette.hotPink
    BackHandler { drag.menu = null }
    // Daneben tippen schließt; und solange die Griffe da sind, blättert nichts
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { drag.menu = null } }.pointerInput(Unit) { detectDragGestures { c, _ -> c.consume() } })
    val (w, h) = g.cell * to.w to g.cell * to.h
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(with(density) { w.toDp() }, with(density) { h.toDp() }).padding(Style.gap)
        .background(color.copy(alpha = if (to == p) 0f else 0.18f), RoundedCornerShape(8.dp)).border(2.dp, color, RoundedCornerShape(8.dp)))
    // Das Raster meldet sich beim Ziehen neu; als Schlüssel bräche es die Geste ab
    val cell by rememberUpdatedState(g.cell)
    val touch = with(density) { HANDLE.toPx() }
    val inset = with(density) { Style.gap.toPx() }
    for (side in Side.entries) {
        val edge = with(density) { 9.dp.toPx() }
        val center = (at + when (side) {
            Side.LEFT -> Offset(inset, h / 2)
            Side.TOP -> Offset(w / 2, inset)
            Side.RIGHT -> Offset(w - inset, h / 2)
            Side.BOTTOM -> Offset(w / 2, h - inset)
        }).let { Offset(it.x.coerceIn(edge, constraints.maxWidth - edge), it.y.coerceIn(edge, constraints.maxHeight - edge)) } // am Displayrand nicht abgeschnitten
        Box(
            Modifier.offset { IntOffset((center.x - touch / 2).roundToInt(), (center.y - touch / 2).roundToInt()) }.size(HANDLE)
                .semantics { contentDescription = tr("resize {}", side.label) }
                .pointerInput(p, side) {
                    // Der Griff wandert mit dem Rahmen: gemessen wird deshalb am Finger auf der Seite
                    var from = Offset.Zero
                    detectDragGestures(
                        onDragStart = { from = drag.finger },
                        onDragCancel = { to = p },
                        onDragEnd = {
                            // Ohne Platz springt der Rahmen zurück
                            if (to != p && app.widgets.resize(to, GRID_COLS, rows)) drag.menu = to else to = p
                        },
                    ) { change, _ ->
                        change.consume()
                        val way = drag.finger - from
                        val cells = ((if (side == Side.LEFT || side == Side.RIGHT) way.x else way.y) / cell).roundToInt()
                        val next = Arrange.stretch(p, side, cells, GRID_COLS, rows)
                        if (next != to) { to = next; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(16.dp).background(Palette.background, CircleShape).padding(2.dp).background(color, CircleShape)) }
    }
    // Unter der Kachel, sonst darüber; füllt sie die ganze Seite, liegt die Leiste darin
    val bar = with(density) { 56.dp.toPx() }
    val y = when {
        at.y + h + bar <= constraints.maxHeight -> at.y + h
        at.y - bar >= 0 -> at.y - bar
        else -> at.y + h - bar - touch / 2
    }
    Row(
        Modifier.align(Alignment.TopCenter).offset { IntOffset(0, y.roundToInt()) }.padding(top = 8.dp)
            .background(Palette.surface, RoundedCornerShape(8.dp)).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlineButton(tr("more"), Palette.lilac) { drag.more = true }
        OutlineButton(tr("remove")) { app.widgets.remove(p); drag.menu = null }
        OutlineButton(tr("done")) { drag.menu = null }
    }
}

private val HANDLE = 44.dp
