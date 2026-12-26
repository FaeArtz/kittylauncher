package art.faeartz.kittylauncher.owl

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

const val GRID_COLS = 4

/** Rasterzellen einer Seite für den verfügbaren Platz: quadratisch, 4 breit. */
fun gridRows(widthDp: Float, heightDp: Float): Int = (heightDp / (widthDp / GRID_COLS)).toInt().coerceAtLeast(1)

/** Eine Widget-Seite; [visible] startet die Widgets darauf, unsichtbare ruhen. */
@Composable
fun WidgetPage(app: KittyApp, page: Int, visible: Boolean, onAdd: () -> Unit) {
    val widgets = app.widgets
    val placements by widgets.placements.collectAsState()
    val mine = placements.filter { it.page == page }
    var menuFor by remember { mutableStateOf<Placement?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cell = maxWidth / GRID_COLS
        val rows = gridRows(maxWidth.value, maxHeight.value)
        mine.forEach { p ->
            key(p.instance) {
                val host = remember(p.instance) { widgets.host(p) }
                Box(
                    Modifier.offset(cell * p.col, cell * p.row).size(cell * p.w, cell * p.h).padding(4.dp),
                ) {
                    if (host == null) {
                        Missing(p) { menuFor = p }
                    } else {
                        WidgetTile(app, host, p, cell, visible) { menuFor = p }
                    }
                }
            }
        }
        if (mine.isEmpty()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("noch keine widgets hier", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlineButton("+ widget", onClick = onAdd)
            }
        } else {
            Text("+", color = Palette.dim, fontFamily = Mono, fontSize = 18.sp,
                modifier = Modifier.align(Alignment.BottomEnd).clickable(onClick = onAdd).padding(12.dp))
        }
        menuFor?.let { p ->
            TileMenu(p, onDismiss = { menuFor = null }, onRemove = { widgets.remove(p); menuFor = null }) { to ->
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
    ) { Text("widget fehlt:\n${p.widget}", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp) }
}

@Composable
private fun WidgetTile(app: KittyApp, host: WidgetHost, p: Placement, cell: Dp, visible: Boolean, onMenu: () -> Unit) {
    val tree by host.tree.collectAsState()
    val error by host.error.collectAsState()
    val renders = host.renders.collectAsState()
    val frame = remember { mutableLongStateOf(0L) }
    val animated = remember(host) { host.animated }

    LaunchedEffect(cell, p.w, p.h) { host.setTile(p.w, p.h, cell.value * p.w, cell.value * p.h) }
    DisposableEffect(visible) {
        if (visible) host.start()
        onDispose { host.stop() }
    }
    // Widgets, die `time` lesen, zeichnen ihre Canvases flüssig neu, solange die Seite zu sehen ist
    LaunchedEffect(visible, animated) {
        if (!visible || !animated) return@LaunchedEffect
        while (isActive) {
            delay(1000L / 30)
            frame.longValue++
        }
    }
    val ctx = remember(host) {
        OwlContext(
            fire = { h, args -> host.fire(h, args) },
            draw = { c, w, h -> host.draw(c, w, h) },
            frame = frame,
            renders = renders,
            icon = { pkg -> withContext(Dispatchers.IO) { app.apps.packageIcon(pkg) } },
        )
    }
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Palette.surface.copy(alpha = 0.85f))
            .border(1.dp, Palette.surfaceHigh, RoundedCornerShape(8.dp))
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

@Composable
private fun TileMenu(p: Placement, onDismiss: () -> Unit, onRemove: () -> Unit, onMove: (Placement) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("widget ${p.w}×${p.h}", color = Palette.lilac, fontFamily = Mono, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("breiter") { onMove(p.copy(w = p.w + 1)) }
                OutlineButton("schmaler") { onMove(p.copy(w = p.w - 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("höher") { onMove(p.copy(h = p.h + 1)) }
                OutlineButton("flacher") { onMove(p.copy(h = p.h - 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("←") { onMove(p.copy(col = p.col - 1)) }
                OutlineButton("↑") { onMove(p.copy(row = p.row - 1)) }
                OutlineButton("↓") { onMove(p.copy(row = p.row + 1)) }
                OutlineButton("→") { onMove(p.copy(col = p.col + 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("seite ←") { onMove(p.copy(page = p.page - 1)) }
                OutlineButton("seite →") { onMove(p.copy(page = p.page + 1)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("entfernen", onClick = onRemove)
                OutlineButton("fertig", onClick = onDismiss)
            }
        }
    }
}

/** Katalog → Rechte ansehen → hinzufügen. Nichts wird gestartet, bevor man bestätigt. */
@Composable
fun AddWidgetDialog(app: KittyApp, page: Int, rows: Int, onImport: () -> Unit, onDone: (Placement?) -> Unit) {
    var entries by remember { mutableStateOf<List<CatalogEntry>?>(null) }
    var chosen by remember { mutableStateOf<CatalogEntry?>(null) }
    var rights by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(Unit) { entries = withContext(Dispatchers.IO) { app.widgets.catalog.entries() } }
    LaunchedEffect(chosen) { rights = chosen?.let { app.widgets.rights(it.source) } }
    Dialog(onDismissRequest = { onDone(null) }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).background(Palette.surface, RoundedCornerShape(8.dp))
                .border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val c = chosen
            val r = rights
            if (c == null) {
                Text("widget hinzufügen", color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(entries.orEmpty(), key = { it.id }) { e ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = e }.padding(vertical = 8.dp)) {
                            Text(e.title, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(if (e.bundled) "dabei" else "importiert", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(".owl importieren", onClick = onImport)
                    OutlineButton("abbrechen") { onDone(null) }
                }
            } else if (r == null) {
                Text("…", color = Palette.dim, fontFamily = Mono)
            } else if (r.has("error")) {
                Text(c.title, color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
                Text("lässt sich nicht laden: Zeile ${r.optInt("line")}: ${r.optString("error")}", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                OutlineButton("zurück") { chosen = null }
            } else {
                Text(c.title, color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
                r.optString("description").takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp) }
                Rights(r)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("hinzufügen") {
                        val size = r.optJSONArray("size")
                        val w = size?.optDouble(0, 2.0)?.toInt() ?: 2
                        val h = size?.optDouble(1, 2.0)?.toInt() ?: 2
                        onDone(app.widgets.add(c, w, h, page, GRID_COLS, rows))
                    }
                    OutlineButton("zurück") { chosen = null }
                }
            }
        }
    }
}

/** Was das Widget darf, in Klartext. Leer = es zeigt nur an. */
@Composable
private fun Rights(r: JSONObject) {
    fun list(k: String): List<String> = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    val groups = listOf(
        "führt im Arch aus" to list("commands"),
        "verbindet sich mit" to list("hosts"),
        "liest Dateien im Arch" to list("files"),
        "liest vom Handy" to list("android"),
        "kann auslösen" to list("actions"),
    ).filter { it.second.isNotEmpty() }
    if (groups.isEmpty()) {
        Text("dieses widget zeigt nur an: keine befehle, kein netz, keine dateien.", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
        return
    }
    Column(Modifier.border(1.dp, Palette.selection, RoundedCornerShape(6.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (title, items) ->
            Text(title, color = Palette.pink, fontFamily = Mono, fontSize = 12.sp)
            items.forEach { Text("  $it", color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, maxLines = 3) }
        }
    }
}
