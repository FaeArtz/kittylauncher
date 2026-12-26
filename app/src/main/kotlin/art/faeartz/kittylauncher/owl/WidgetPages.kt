package art.faeartz.kittylauncher.owl

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.cats.Cats
import art.faeartz.kittylauncher.cats.CatsTile
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Tile
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject

const val GRID_COLS = 4

/** Rasterzellen einer Seite für den verfügbaren Platz: quadratisch, 4 breit. */
fun gridRows(widthDp: Float, heightDp: Float): Int = (heightDp / (widthDp / GRID_COLS)).toInt().coerceAtLeast(1)

/** Eine Widget-Seite; [visible] startet die Widgets darauf, unsichtbare ruhen. */
@Composable
fun WidgetPage(app: KittyApp, page: Int, visible: Boolean, onAdd: () -> Unit) {
    val widgets = app.widgets
    val placements by widgets.placements.collectAsState()
    val generation by widgets.generation.collectAsState()
    val mine = placements.filter { it.page == page }
    var menuFor by remember { mutableStateOf<Placement?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Querformat/aufgeklappt: die Zelle ist dann breit, die Seite flach. So klein, dass die belegten Reihen passen
        val usedRows = mine.maxOfOrNull { it.row + it.h } ?: 1
        // Cover-Display: lieber lesbar und zum Blättern als alles winzig
        val scrolls = art.faeartz.kittylauncher.ui.Compact.now() && maxWidth < 500.dp && maxWidth / GRID_COLS * usedRows > maxHeight
        val cell = if (scrolls) maxWidth / GRID_COLS else minOf(maxWidth / GRID_COLS, maxHeight / usedRows)
        val rows = maxOf(usedRows, (maxHeight / cell).toInt())
        val area = if (scrolls) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
        Box(area) { Box(if (scrolls) Modifier.fillMaxWidth().height(cell * usedRows) else Modifier.fillMaxSize()) { mine.forEach { p ->
            key(p.instance) {
                val native = p.widget == Cats.WIDGET
                val host = remember(p.instance, generation) { if (native) null else widgets.host(p) }
                Box(
                    Modifier.offset(cell * p.col, cell * p.row).size(cell * p.w, cell * p.h).padding(4.dp),
                ) {
                    if (native) {
                        CatsTile(app, visible) { menuFor = p }
                    } else if (host == null) {
                        Missing(p) { menuFor = p }
                    } else {
                        WidgetTile(app, host, p, cell, visible) { menuFor = p }
                    }
                }
            }
        } } }
        if (mine.isEmpty()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("no widgets here yet", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlineButton("+ widget", onClick = onAdd)
            }
        } else {
            Text("+", color = Palette.dim, fontFamily = Mono, fontSize = 18.sp,
                modifier = Modifier.align(Alignment.BottomEnd).clickable(onClick = onAdd).padding(12.dp))
        }
        menuFor?.let { p ->
            TileMenu(app, p, onDismiss = { menuFor = null }, onRemove = { widgets.remove(p); menuFor = null }) { to ->
                if (widgets.move(p, to, GRID_COLS, rows)) menuFor = to
            }
        }
    }
}

@Composable
private fun Missing(p: Placement, onMenu: () -> Unit) {
    Box(
        Modifier.fillMaxSize().border(1.dp, Palette.selection, RoundedCornerShape(8.dp))
            .pointerInput(p) { detectTapGestures(onLongPress = { onMenu() }) },
        contentAlignment = Alignment.Center,
    ) { Text("widget missing:\n${p.widget}", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp) }
}

@Composable
private fun WidgetTile(app: KittyApp, host: WidgetHost, p: Placement, cell: Dp, visible: Boolean, onMenu: () -> Unit) {
    val tree by host.tree.collectAsState()
    val error by host.error.collectAsState()
    val renders = host.renders.collectAsState()
    val frame = remember { mutableLongStateOf(0L) }
    val animated = remember(host) { host.animated }

    // host im Schlüssel: nach "aktualisieren" kommt ein neuer Host, der muss gestartet werden (Ashleys Fund)
    LaunchedEffect(host, cell, p.w, p.h) { host.setTile(p.w, p.h, cell.value * p.w, cell.value * p.h) }
    DisposableEffect(visible, host) {
        if (visible) host.start()
        onDispose { host.stop() }
    }
    // Widgets, die `time` lesen, zeichnen ihre Canvases flüssig neu, solange die Seite zu sehen ist.
    // host im Schlüssel: sonst treibt die Schleife nach einem Update weiter den geschlossenen alten Host an
    LaunchedEffect(visible, animated, host) {
        if (!visible || !animated) return@LaunchedEffect
        while (isActive) {
            val pause = 1000L / host.fps
            delay(pause)
            if (host.framed) host.frame()
            frame.longValue++
        }
    }
    // Die Kachel kann wandern (neue Placement): das Menü soll immer die aktuelle öffnen
    val shown = rememberUpdatedState(visible)
    val currentMenu by rememberUpdatedState(onMenu)
    val ctx = remember(host) {
        OwlContext(
            fire = { h, args -> host.fire(h, args) },
            draw = { c, w, h -> host.draw(c, w, h) },
            frame = frame,
            renders = renders,
            images = host.images,
            visible = shown,
            web = host.web,
            net = { host.allowed(RightKinds.NET) },
            seconds = { host.seconds.toFloat() },
            problem = { host.problem(it) },
            menu = { currentMenu() },
        )
    }
    val title = remember(host) { app.widgets.catalog.source(p.widget)?.let { Catalog.title(it, "") } }
    Tile(title, Modifier.fillMaxSize()
            .pointerInput(p.instance) { detectTapGestures(onLongPress = { onMenu() }) },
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
private fun TileMenu(app: KittyApp, p: Placement, onDismiss: () -> Unit, onRemove: () -> Unit, onMove: (Placement) -> Unit) {
    var showRights by remember { mutableStateOf(false) }
    if (showRights) {
        RightsDialog(app, p.widget) { showRights = false }
        return
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("widget ${p.w}×${p.h}", color = Palette.lilac, fontFamily = Mono, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("wider") { onMove(p.copy(w = p.w + 1)) }
                OutlineButton("narrower") { onMove(p.copy(w = p.w - 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("taller") { onMove(p.copy(h = p.h + 1)) }
                OutlineButton("shorter") { onMove(p.copy(h = p.h - 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("←") { onMove(p.copy(col = p.col - 1)) }
                OutlineButton("↑") { onMove(p.copy(row = p.row - 1)) }
                OutlineButton("↓") { onMove(p.copy(row = p.row + 1)) }
                OutlineButton("→") { onMove(p.copy(col = p.col + 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("page ←") { onMove(p.copy(page = p.page - 1)) }
                OutlineButton("page →") { onMove(p.copy(page = p.page + 1)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.widget != Cats.WIDGET) OutlineButton("permissions") { showRights = true }
                OutlineButton("remove", onClick = onRemove)
                OutlineButton("done", onClick = onDismiss)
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
            Text("permissions", color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
            val r = rights
            val used = r?.let { RightKinds.used(it) }.orEmpty()
            when {
                r == null -> Text("…", color = Palette.dim, fontFamily = Mono)
                used.isEmpty() -> Text("this widget needs no permissions.", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                else -> {
                    Text("revoked means: it gets an error instead of the values, actions are refused.", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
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
                        Text("commands in termux instead of arch", color = if (tx) Palette.foreground else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                        Text("e.g. for termux-api like termux-battery-status", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    }
                }
            }
            OutlineButton("done", onClick = onDismiss)
        }
    }
}

/** Dieselbe Form wie die Rechte eines OWL-Widgets. */
