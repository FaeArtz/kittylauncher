package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Style
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** Raster einer Seite, wie es gerade auf dem Schirm liegt. */
class PageGrid(val at: LayoutCoordinates, val cell: Float, val rows: Int)

/**
 * Eine Kachel am Finger. Den langen Druck erkennt das Widget selbst (manche brauchen ihn für sich) und ruft [hold];
 * ab da gehört der Finger dem Rahmen um alle Seiten, denn die Kachel selbst verschwindet beim Blättern.
 */
class TileDrag(private val widgets: Widgets) {
    /** Angehoben; bleibt der Finger still, kommt beim Loslassen das Menü oder die eigene Aktion des Widgets. */
    var held by mutableStateOf<Placement?>(null); private set
    var moving by mutableStateOf(false); private set
    var finger by mutableStateOf(Offset.Zero); private set
    /** Abstand vom Finger zur Ecke der Kachel. */
    var grab = Offset.Zero; private set
    var target by mutableStateOf<Placement?>(null); private set
    /** Alle Kacheln, so wie sie nach dem Loslassen lägen; null, wenn kein Platz ist. */
    private var result: List<Placement>? = null
    var fits by mutableStateOf(false); private set
    /** Lang gedrückte Kachel, um sie stehen die Griffe ([TileHandles]). */
    private var chosen by mutableStateOf<Placement?>(null)
    var menu: Placement?
        get() = chosen
        set(v) { chosen = v; if (v == null) more = false }
    /** Statt der Griffe das ganze Menü. */
    var more by mutableStateOf(false)
    /** Bild der Kachel; fehlt es, reicht der Rahmen. */
    var picture by mutableStateOf<ImageBitmap?>(null)
    /** Seite unter dem Finger, null während des Blätterns. */
    var page: Int? = null
        set(v) { field = v; aim() }
    /** Dorthin soll geblättert werden. */
    var goTo by mutableStateOf<Int?>(null)
    val grids = HashMap<Int, PageGrid>()
    var frame: LayoutCoordinates? = null
    private var tracking = false
    private var start = Offset.Zero
    private var still: (() -> Unit)? = null

    /** Ecke einer Zelle, gemessen im Rahmen um die Seiten. */
    fun corner(g: PageGrid, col: Int, row: Int): Offset? {
        val f = frame?.takeIf { it.isAttached } ?: return null
        if (!g.at.isAttached) return null
        return f.localPositionOf(g.at, Offset(col * g.cell, row * g.cell))
    }

    /** [own]: was das Widget selbst mit langem Drücken macht, statt des Menüs. */
    fun hold(p: Placement, own: (() -> Unit)? = null) {
        // Eine ganze Seite zieht man nicht, da kommt gleich das Menü
        if (p.full) { if (own != null) own() else { menu = p; more = true }; return }
        val from = grids[p.page]?.let { corner(it, p.col, p.row) }
        if (!tracking || from == null) { if (own != null) own() else menu = p; return }
        still = own
        start = finger
        grab = finger - from
        picture = null
        moving = false
        page = p.page
        held = p
    }

    fun down(at: Offset) { tracking = true; finger = at }

    fun move(at: Offset, slop: Float) {
        finger = at
        if (held == null) return
        if (!moving && (at - start).getDistance() > slop) moving = true
        aim()
    }

    fun up() {
        val p = held
        val r = result
        val own = still
        val dragged = moving
        cancel()
        if (p == null) return
        if (dragged) r?.let(widgets::arrange) else if (own != null) own() else menu = p
    }

    fun cancel() { tracking = false; held = null; moving = false; target = null; result = null; fits = false; picture = null; still = null }

    private fun aim() {
        val p = held
        val g = page?.let { grids[it] }
        val origin = g?.let { corner(it, 0, 0) }
        if (p == null || !moving || g == null || origin == null) { target = null; result = null; fits = false; return }
        // Leere Seiten im Querformat haben nur eine Zeile, wachsen aber mit
        val rows = maxOf(g.rows, p.h)
        val at = (finger - grab - origin) / g.cell
        val to = p.copy(page = page!!, col = at.x.roundToInt().coerceIn(0, (GRID_COLS - p.w).coerceAtLeast(0)), row = at.y.roundToInt().coerceIn(0, rows - p.h))
        if (to == target) return
        target = to
        result = Arrange.drop(widgets.placements.value, to, GRID_COLS, rows)
        fits = result != null
    }
}

/** Um eine Kachel: blass, solange sie am Finger hängt, und einmal fotografiert für das Bild daran. */
@Composable
fun Modifier.draggedTile(drag: TileDrag, p: Placement): Modifier {
    val held = drag.held?.instance == p.instance
    if (!held) return this
    val layer = rememberGraphicsLayer()
    LaunchedEffect(Unit) {
        withFrameNanos {}
        drag.picture = runCatching { layer.toImageBitmap() }.getOrNull()
    }
    return graphicsLayer { alpha = if (drag.moving) 0.25f else 1f }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }
}

/** Rahmen um alle Seiten: führt die Kachel am Finger, blättert am Rand und bietet entfernte Kacheln zum Zurückholen an. */
@Composable
fun TileDragLayer(app: KittyApp, drag: TileDrag, pager: PagerState, firstPage: Int, modifier: Modifier, content: @Composable () -> Unit) {
    val slop = LocalViewConfiguration.current.touchSlop
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var width by remember { mutableFloatStateOf(0f) }
    val edge = with(density) { 28.dp.toPx() }
    LaunchedEffect(drag, pager) {
        snapshotFlow { if (pager.isScrollInProgress) null else pager.currentPage }.collect { drag.page = it }
    }
    LaunchedEffect(drag.goTo) {
        val to = drag.goTo ?: return@LaunchedEffect
        // Die Seite kann gerade erst entstehen
        kotlinx.coroutines.withTimeoutOrNull(1000) { snapshotFlow { pager.pageCount }.first { it > to } }
        if (to < pager.pageCount) pager.animateScrollToPage(to)
        drag.goTo = null
    }
    LaunchedEffect(drag.held) { if (drag.held != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    val side by remember { derivedStateOf { if (!drag.moving) 0 else if (drag.finger.x < edge) -1 else if (drag.finger.x > width - edge) 1 else 0 } }
    LaunchedEffect(side, firstPage) {
        while (side != 0) {
            delay(550)
            val to = pager.currentPage + side
            if (to in firstPage until pager.pageCount) pager.animateScrollToPage(to)
        }
    }
    Box(modifier.onGloballyPositioned { drag.frame = it; width = it.size.width.toFloat() }.pointerInput(drag, slop) {
        awaitEachGesture {
            // Initial: vor den Kacheln, dem Blättern und der App-Liste
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            drag.down(first.position)
            try {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val c = e.changes.firstOrNull { it.id == first.id }
                    val mine = drag.held != null
                    // Bricht Android die Geste ab, kommt das Loslassen schon verbraucht an
                    if (c == null || c.isConsumed) break
                    if (mine) e.changes.forEach { it.consume() }
                    if (!c.pressed) { if (mine) drag.up(); break }
                    drag.move(c.position, slop)
                }
            } finally {
                drag.cancel()
            }
        }
    }) {
        content()
        val p = drag.held
        if (p != null && drag.moving) {
            val here = drag.target
            val g = here?.let { drag.grids[it.page] }
            val corner = if (here != null && g != null) drag.corner(g, here.col, here.row) else null
            if (corner != null && g != null) {
                val color = if (drag.fits) Palette.lilac else Palette.hotPink
                Box(Modifier.offset { IntOffset(corner.x.roundToInt(), corner.y.roundToInt()) }
                    .size(with(density) { (g.cell * p.w).toDp() }, with(density) { (g.cell * p.h).toDp() }).padding(Style.gap)
                    .background(color.copy(alpha = 0.18f), RoundedCornerShape(8.dp)).border(2.dp, color, RoundedCornerShape(8.dp)))
            }
            val size = drag.grids[p.page]?.cell ?: g?.cell
            val pic = drag.picture
            if (pic != null) Box(Modifier.offset { (drag.finger - drag.grab).let { IntOffset(it.x.roundToInt() + Style.gap.roundToPx(), it.y.roundToInt() + Style.gap.roundToPx()) } }
                .size(with(density) { pic.width.toDp() }, with(density) { pic.height.toDp() })
                .graphicsLayer { alpha = 0.9f; scaleX = 1.03f; scaleY = 1.03f }.drawBehind { drawImage(pic) })
            else if (size != null) Box(Modifier.offset { (drag.finger - drag.grab).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .size(with(density) { (size * p.w).toDp() }, with(density) { (size * p.h).toDp() }).padding(Style.gap)
                .background(Palette.surface.copy(alpha = 0.8f), RoundedCornerShape(8.dp)))
        }
        drag.menu?.takeIf { !drag.more }?.let { p -> BoxWithConstraints(Modifier.fillMaxSize()) { TileHandles(app, drag, p) } }
        val gone by app.widgets.removed.collectAsState()
        gone?.let { r ->
            LaunchedEffect(r) { delay(8_000); app.widgets.forgetRemoved(r) }
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).background(Palette.surface, RoundedCornerShape(8.dp))
                    .border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("widget removed"), color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp)
                Text(tr("undo"), color = Palette.pink, fontFamily = Mono, fontSize = 13.sp,
                    modifier = Modifier.clickable { app.widgets.undoRemove(drag.grids[r.page]?.rows ?: (r.row + r.h)) }.padding(horizontal = 14.dp, vertical = 12.dp))
            }
        }
    }
}
