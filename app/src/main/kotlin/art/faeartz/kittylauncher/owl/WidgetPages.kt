package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.cats.CatsTile
import art.faeartz.kittylauncher.pet.PetDialog
import art.faeartz.kittylauncher.pet.PetTile
import art.faeartz.kittylauncher.pet.Pets
import art.faeartz.kittylauncher.terminal.CommandDialog
import art.faeartz.kittylauncher.terminal.TerminalTile
import art.faeartz.kittylauncher.terminal.TileTerminals
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Style
import art.faeartz.kittylauncher.ui.Tile
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject

const val GRID_COLS = 4

/** Rasterzellen einer Seite für den verfügbaren Platz: quadratisch, 4 breit. */
fun gridRows(widthDp: Float, heightDp: Float): Int = (heightDp / (widthDp / GRID_COLS)).toInt().coerceAtLeast(1)

/** Eine Widget-Seite; [visible] startet die Widgets darauf, unsichtbare ruhen. */
@Composable
fun WidgetPage(app: KittyApp, page: Int, visible: Boolean, drag: TileDrag, onAdd: () -> Unit) {
    val widgets = app.widgets
    val placements by widgets.placements.collectAsState()
    val generation by widgets.generation.collectAsState()
    val mine = placements.filter { it.page == page }
    DisposableEffect(drag, page) { onDispose { drag.grids.remove(page) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Querformat/aufgeklappt: die Zelle ist dann breit, die Seite flach. So klein, dass die belegten Reihen passen
        val usedRows = mine.filter { !it.full }.maxOfOrNull { it.row + it.h } ?: 1
        // Cover-Display: lieber lesbar und zum Blättern als alles winzig
        val scrolls = art.faeartz.kittylauncher.ui.Compact.now() && maxWidth < 500.dp && maxWidth / GRID_COLS * usedRows > maxHeight
        val cell = if (scrolls) maxWidth / GRID_COLS else minOf(maxWidth / GRID_COLS, maxHeight / usedRows)
        val rows = maxOf(usedRows, (maxHeight / cell).toInt())
        val cellPx = with(LocalDensity.current) { cell.toPx() }
        val area = if (scrolls) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
        Box(area) { Box((if (scrolls) Modifier.fillMaxWidth().height(cell * usedRows) else Modifier.fillMaxSize())
            .onGloballyPositioned { drag.grids[page] = PageGrid(it, cellPx, rows) }) { mine.forEach { p ->
            key(p.instance) {
                val foreign = AndroidWidgets.of(p.widget)
                val native = foreign || NativeWidget.of(p.widget) != null
                val host = remember(p.instance, generation) { if (native) null else widgets.host(p) }
                Box(
                    (if (p.full) Modifier.size(this@BoxWithConstraints.maxWidth, this@BoxWithConstraints.maxHeight) else Modifier.offset(cell * p.col, cell * p.row).size(cell * p.w, cell * p.h)).padding(Style.gap).draggedTile(drag, p),
                ) {
                    if (p.widget == TileTerminals.WIDGET) {
                        TerminalTile(app, p, visible) { drag.hold(p) }
                    } else if (p.widget == Pets.WIDGET) {
                        PetTile(app, p, visible) { drag.hold(p) }
                    } else if (foreign) {
                        AndroidWidgetTile(app, p) { drag.hold(p) }
                    } else if (native) {
                        CatsTile(app, visible) { own -> drag.hold(p, own) }
                    } else if (host == null) {
                        Missing(p) { drag.hold(p) }
                    } else {
                        WidgetTile(app, host, p, cell, if (p.full) this@BoxWithConstraints.maxHeight else cell * p.h, visible) { own -> drag.hold(p, own) }
                    }
                }
            }
        } } }
        if (mine.isEmpty()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("no widgets here yet"), color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlineButton(tr("+ widget"), onClick = onAdd)
            }
        } else {
            if (mine.none { it.full }) Text("+", color = Palette.dim, fontFamily = Mono, fontSize = 18.sp,
                modifier = Modifier.align(Alignment.BottomEnd).clickable(onClick = onAdd).padding(12.dp))
        }
        drag.menu?.takeIf { it.page == page && drag.more }?.let { p ->
            TileMenu(app, p, onDismiss = { drag.menu = null }, onRemove = { widgets.remove(p); drag.menu = null }, onWhole = {
                val now = widgets.whole(p, !p.full)
                drag.menu = null
                if (now.page != p.page) drag.goTo = now.page
            }) { to ->
                if (widgets.resize(to, GRID_COLS, rows)) drag.menu = to
            }
        }
    }
}

internal object Calm {
    private const val AFTER_MS = 20_000L
    @Volatile private var touched = 0L
    /** So lange hat niemand den Launcher berührt. */
    fun idle(now: Long = android.os.SystemClock.uptimeMillis()): Long = now - touched
    fun touch(now: Long = android.os.SystemClock.uptimeMillis()) { touched = now }
    /** Fasst die Startseite eine Weile niemand an, reicht die halbe Zahl an Bildern. */
    fun pause(ms: Long, now: Long = android.os.SystemClock.uptimeMillis()): Long = if (now - touched > AFTER_MS) ms * 2 else ms
}

/**
 * Wartezeit bis zum nächsten Bild auf einem gemeinsamen Raster: was sich gleichzeitig bewegt (Regen und Tier), fällt so in
 * dasselbe Bild, statt das Handy zweimal zu wecken.
 */
internal fun untilTick(pause: Long, now: Long = android.os.SystemClock.uptimeMillis()): Long {
    val p = pause.coerceAtLeast(1)
    val left = p - now % p
    // Knapp vor dem Strich lohnt ein Bild nicht mehr, das nächste kommt sonst fast sofort
    return if (left < p / 4) left + p else left
}

@Composable
private fun Missing(p: Placement, onMenu: () -> Unit) {
    Box(
        Modifier.fillMaxSize().border(1.dp, Palette.selection, RoundedCornerShape(8.dp))
            .pointerInput(p) { detectTapGestures(onLongPress = { onMenu() }) },
        contentAlignment = Alignment.Center,
    ) { Text(tr("widget missing:\n{}", p.widget), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp) }
}

@Composable
internal fun WidgetTile(app: KittyApp, host: WidgetHost, p: Placement, cell: Dp, height: Dp, visible: Boolean, onHold: ((() -> Unit)?) -> Unit) {
    val tree by host.tree.collectAsState()
    val error by host.error.collectAsState()
    val renders = host.renders.collectAsState()
    val frame = remember { mutableLongStateOf(0L) }
    val animated = remember(host) { host.animated }

    // host im Schlüssel: nach "aktualisieren" kommt ein neuer Host, der muss gestartet werden (Ashleys Fund)
    LaunchedEffect(host, cell, height, p.w, p.h, p.full) {
        if (p.full) host.setTile(GRID_COLS, (height / cell).toInt().coerceAtLeast(1), cell.value * GRID_COLS, height.value)
        else host.setTile(p.w, p.h, cell.value * p.w, cell.value * p.h)
    }
    DisposableEffect(visible, host) {
        val me = Any()
        if (visible) host.start(me)
        onDispose { host.stop(me) }
    }
    // Widgets, die `time` lesen, zeichnen ihre Canvases flüssig neu, solange die Seite zu sehen ist.
    // host im Schlüssel: sonst treibt die Schleife nach einem Update weiter den geschlossenen alten Host an
    LaunchedEffect(visible, animated, host) {
        if (!visible || !animated) return@LaunchedEffect
        while (isActive) {
            delay(untilTick(Calm.pause(1000L / host.fps)))
            if (host.framed) host.frame()
            frame.longValue++
        }
    }
    // Die Kachel kann wandern (neue Placement): das Menü soll immer die aktuelle öffnen
    val shown = rememberUpdatedState(visible)
    val currentHold by rememberUpdatedState(onHold)
    val ctx = remember(host) {
        OwlContext(
            fire = { h, args -> host.fire(h, args) },
            draw = { c, w, h, seen -> host.draw(c, w, h, seen) },
            frame = frame,
            renders = renders,
            framed = { host.framed },
            images = host.images,
            visible = shown,
            web = host.web,
            net = { host.allowed(RightKinds.NET) },
            seconds = { host.seconds.toFloat() },
            problem = { host.problem(it) },
            menu = { currentHold(null) },
            hold = { currentHold(it) },
        )
    }
    val title = remember(host) { app.widgets.catalog.source(p.widget)?.let { Catalog.title(it, "") } }
    // clipToBounds: ein Canvas malt sonst bis auf die Nachbarseite
    Tile(title, Modifier.fillMaxSize().clipToBounds()
            .pointerInput(p.instance) { detectTapGestures(onLongPress = { currentHold(null) }) },
    ) {
        tree?.let { OwlTree(OwlNode(it), ctx) }
        error?.let { e ->
            Text(e, color = Palette.hotPink, fontFamily = Mono, fontSize = 10.sp, maxLines = 4,
                modifier = Modifier.align(Alignment.BottomStart).background(Palette.background.copy(alpha = 0.9f)).padding(6.dp))
        }
        if (tree == null && error == null) {
            Text("…", color = Palette.dim, fontFamily = Mono, modifier = Modifier.align(Alignment.Center))
        }
    }
    LaunchedEffect(host) { host.load() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TileMenu(app: KittyApp, p: Placement, onDismiss: () -> Unit, onRemove: () -> Unit, onWhole: () -> Unit, onResize: (Placement) -> Unit) {
    var showRights by remember { mutableStateOf(false) }
    var showCommand by remember { mutableStateOf(false) }
    var showPet by remember { mutableStateOf(false) }
    if (showPet) {
        PetDialog(app, p.instance, onDismiss)
        return
    }
    if (showCommand) {
        CommandDialog(app, p.instance) { showCommand = false }
        return
    }
    if (showRights) {
        RightsDialog(app, p.widget) { showRights = false }
        return
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (p.full) tr("widget, whole page") else tr("widget {}×{}", p.w, p.h), color = Palette.lilac, fontFamily = Mono, fontSize = 15.sp)
            if (!p.full) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("wider")) { onResize(p.copy(w = p.w + 1)) }
                OutlineButton(tr("narrower")) { onResize(p.copy(w = p.w - 1)) }
            }
            if (!p.full) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("taller")) { onResize(p.copy(h = p.h + 1)) }
                OutlineButton(tr("shorter")) { onResize(p.copy(h = p.h - 1)) }
            }
            Text(if (p.full) tr("it fills its page. make it small again to move it.") else tr("to move it, hold it and drag. the screen edge turns the page."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            app.widgets.host(p)?.let { host ->
                host.switches.forEach { s ->
                    var on by remember(s.name) { mutableStateOf(host.isOn(s)) }
                    Row(Modifier.fillMaxWidth().toggleable(on, role = androidx.compose.ui.semantics.Role.Switch) { on = it; host.set(s, it) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.label, color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(if (on) tr("[on]") else tr("[off]"), color = if (on) Palette.hotPink else Palette.dim, fontFamily = Mono, fontSize = 13.sp)
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(if (p.full) tr("small again") else tr("whole page"), onClick = onWhole)
                if (p.widget == TileTerminals.WIDGET) OutlineButton(tr("command")) { showCommand = true }
                if (p.widget == Pets.WIDGET) OutlineButton(tr("pet")) { showPet = true }
                if (AndroidWidgets.of(p.widget)) {
                    val activity = androidx.compose.ui.platform.LocalContext.current.activity()
                    if (activity != null && app.androidWidgets.configurable(p.instance)) OutlineButton(tr("settings")) { onDismiss(); app.androidWidgets.configure(activity, p.instance) }
                } else if (NativeWidget.of(p.widget) == null) OutlineButton(tr("permissions")) { showRights = true }
                OutlineButton(tr("remove"), onClick = onRemove)
                OutlineButton(tr("done"), onClick = onDismiss)
            }
        }
    }
}

/** Rechte eines Widgets einzeln entziehen oder zurückgeben; gilt für alle seine Kacheln. */
@Composable
private fun RightsDialog(app: KittyApp, widget: String, onDismiss: () -> Unit) {
    var rights by remember { mutableStateOf<JSONObject?>(null) }
    var revoked by remember { mutableStateOf(app.widgets.permissions.revoked(widget)) }
    LaunchedEffect(widget) { rights = app.widgets.catalog.source(widget)?.let { app.widgets.rights(it) } ?: JSONObject() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(tr("permissions"), color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
            val r = rights
            val used = r?.let { RightKinds.used(it) }.orEmpty()
            when {
                r == null -> Text("…", color = Palette.dim, fontFamily = Mono)
                used.isEmpty() -> Text(tr("this widget needs no permissions."), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                else -> {
                    Text(tr("revoked means: it gets an error instead of the values, actions are refused."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    for (cat in used) {
                        val on = cat !in revoked
                        Row(Modifier.fillMaxWidth().clickable {
                            app.widgets.setAllowed(widget, cat, !on)
                            revoked = app.widgets.permissions.revoked(widget)
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (on) "[x] " else "[ ] ", color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                            Text(RightKinds.label(cat), color = if (on) Palette.foreground else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                        }
                    }
                }
            }
            // Befehle in Termux statt im Arch: nur sinnvoll, wenn das Widget Befehle hat und Termux da ist
            if (RightKinds.SHELL in r?.let { RightKinds.used(it) }.orEmpty() && app.termux.installed) {
                var tx by remember { mutableStateOf(app.widgets.permissions.termux(widget)) }
                Row(Modifier.fillMaxWidth().clickable {
                    tx = !tx
                    app.widgets.permissions.setTermux(widget, tx)
                    app.widgets.rightsChanged(widget)
                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (tx) "[x] " else "[ ] ", color = if (tx) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                    Column {
                        Text(tr("commands in termux instead of arch"), color = if (tx) Palette.foreground else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                        Text(tr("e.g. for termux-api like termux-battery-status"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    }
                }
            }
            OutlineButton(tr("done"), onClick = onDismiss)
        }
    }
}
