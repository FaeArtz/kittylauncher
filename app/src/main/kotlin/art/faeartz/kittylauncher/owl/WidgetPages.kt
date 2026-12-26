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
import art.faeartz.kittylauncher.cats.Cats
import art.faeartz.kittylauncher.cats.CatsTile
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
    val generation by widgets.generation.collectAsState()
    val mine = placements.filter { it.page == page }
    var menuFor by remember { mutableStateOf<Placement?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Querformat/aufgeklappt: die Zelle ist dann breit, die Seite flach. So klein, dass die belegten Reihen passen
        val usedRows = mine.maxOfOrNull { it.row + it.h } ?: 1
        val cell = minOf(maxWidth / GRID_COLS, maxHeight / usedRows)
        val rows = maxOf(usedRows, (maxHeight / cell).toInt())
        mine.forEach { p ->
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
    ) { Text("widget fehlt:\n${p.widget}", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp) }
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
    // Widgets, die `time` lesen, zeichnen ihre Canvases flüssig neu, solange die Seite zu sehen ist
    LaunchedEffect(visible, animated) {
        if (!visible || !animated) return@LaunchedEffect
        while (isActive) {
            delay(1000L / 30)
            frame.longValue++
        }
    }
    // Die Kachel kann wandern (neue Placement): das Menü soll immer die aktuelle öffnen
    val currentMenu by rememberUpdatedState(onMenu)
    val ctx = remember(host) {
        OwlContext(
            fire = { h, args -> host.fire(h, args) },
            draw = { c, w, h -> host.draw(c, w, h) },
            frame = frame,
            renders = renders,
            icon = { pkg -> withContext(Dispatchers.IO) { app.apps.packageIcon(pkg) } },
            menu = { currentMenu() },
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.widget != Cats.WIDGET) OutlineButton("rechte") { showRights = true }
                OutlineButton("entfernen", onClick = onRemove)
                OutlineButton("fertig", onClick = onDismiss)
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
            Text("rechte", color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
            val r = rights
            val used = r?.let { RightKinds.used(it) }.orEmpty()
            when {
                r == null -> Text("…", color = Palette.dim, fontFamily = Mono)
                used.isEmpty() -> Text("dieses widget braucht keine rechte.", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                else -> {
                    Text("entzogen heißt: es bekommt statt der werte einen fehler, aktionen werden verweigert.", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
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
                        Text("befehle in termux statt im arch", color = if (tx) Palette.foreground else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                        Text("z. b. für termux-api wie termux-battery-status", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    }
                }
            }
            OutlineButton("fertig", onClick = onDismiss)
        }
    }
}

/** Dieselbe Form wie die Rechte eines OWL-Widgets. */
private val CATS_INFO: JSONObject get() = JSONObject()
    .put("description", "Pixelkatzen, die zeigen, wer hungrig ist: Futter, Klo, Medikamente, Gewicht, Tierarzt, mit Verlauf und Erinnerungen")
    .put("size", JSONArray(listOf(4, 2)))
    .put("actions", JSONArray(listOf("erinnerungen (aus, bis du sie einschaltest)")))

private sealed interface Pick {
    data class Local(val e: CatalogEntry) : Pick
    data class Store(val e: StoreEntry) : Pick
}

/**
 * Katalog → Rechte ansehen → hinzufügen. Nichts wird gestartet, bevor man bestätigt. Aus dem Store wird erst
 * geladen und geprüft, die Rechte rechnet die App dann selbst aus dem Quelltext.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddWidgetDialog(app: KittyApp, page: Int, rows: Int, onImport: () -> Unit, onDone: (Placement?) -> Unit) {
    val widgets = app.widgets
    val client = widgets.storeClient
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("dabei") }
    var entries by remember { mutableStateOf<List<CatalogEntry>?>(null) }
    var store by remember { mutableStateOf<StoreClient.Result?>(null) }
    var pick by remember { mutableStateOf<Pick?>(null) }
    var source by remember { mutableStateOf<String?>(null) }
    var rights by remember { mutableStateOf<JSONObject?>(null) }
    var added by remember { mutableStateOf<JSONObject?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) { entries = withContext(Dispatchers.IO) { widgets.catalog.entries() } }
    LaunchedEffect(tab) { if (tab == "store" && store == null) store = client.catalog() }
    LaunchedEffect(pick) {
        source = null; rights = null; added = null; problem = null
        when (val p = pick) {
            null -> {}
            is Pick.Local -> { source = p.e.source; rights = if (p.e.native) CATS_INFO else widgets.rights(p.e.source) }
            is Pick.Store -> try {
                val text = client.download(p.e)
                val r = widgets.rights(text)
                // Update: was kommt an Rechten dazu, das vorher nicht da war?
                if (client.isInstalled(p.e.id)) client.source(p.e.id)?.let { added = RightKinds.added(widgets.rights(it), r) }
                source = text; rights = r
            } catch (e: Exception) {
                problem = e.message ?: e.toString()
            }
        }
    }
    Dialog(onDismissRequest = { onDone(null) }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 600.dp).background(Palette.surface, RoundedCornerShape(8.dp))
                .border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val p = pick
            val r = rights
            if (p == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("widget hinzufügen", color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    for (t in listOf("dabei", "store")) {
                        Text(t, color = if (tab == t) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp,
                            modifier = Modifier.clickable { tab = t }.padding(vertical = 4.dp))
                    }
                }
                if (tab == "dabei") {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(entries.orEmpty(), key = { it.id }) { e ->
                            Row(Modifier.fillMaxWidth().clickable { pick = Pick.Local(e) }.padding(vertical = 8.dp)) {
                                Text(e.title, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Text(if (e.bundled) "dabei" else if (e.fromStore) "store" else "importiert", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton(".owl importieren", onClick = onImport)
                        OutlineButton("abbrechen") { onDone(null) }
                    }
                } else {
                    StoreList(store, client, refresh, onPick = { pick = Pick.Store(it) }, onRetry = { store = null; scope.launch { store = client.catalog() } })
                    OutlineButton("abbrechen") { onDone(null) }
                }
            } else {
                val title = when (p) { is Pick.Local -> p.e.title; is Pick.Store -> p.e.name }
                Text(title, color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
                if (p is Pick.Store) {
                    Text(listOf(p.e.author.ifBlank { null }?.let { "von $it" }, "v${p.e.version}", p.e.license.ifBlank { null }).filterNotNull().joinToString(" · "),
                        color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                }
                when {
                    problem != null -> {
                        Text("geht nicht: $problem", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                        OutlineButton("zurück") { pick = null }
                    }
                    r == null -> Text(if (p is Pick.Store) "lade und prüfe…" else "…", color = Palette.dim, fontFamily = Mono)
                    r.has("error") -> {
                        Text("lässt sich nicht laden: Zeile ${r.optInt("line")}: ${r.optString("error")}", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                        OutlineButton("zurück") { pick = null }
                    }
                    else -> {
                        r.optString("description").takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp) }
                        val extra = added
                        if (extra != null && extra.length() > 0) {
                            Text("neu in dieser version:", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                            Rights(extra)
                            Text("bisher schon:", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                        }
                        Rights(r)
                        val update = p is Pick.Store && client.isInstalled(p.e.id)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (update) {
                                val e = (p as Pick.Store).e
                                val tiles = widgets.placements.value.count { it.widget == "store:${e.id}" }
                                OutlineButton(if (tiles > 0) "deinstallieren ($tiles kachel${if (tiles == 1) "" else "n"})" else "deinstallieren", Palette.dim) {
                                    widgets.uninstallStore(e.id)
                                    refresh++
                                    pick = null
                                }
                                OutlineButton("aktualisieren") {
                                    val e = (p as Pick.Store).e
                                    client.install(e, source ?: return@OutlineButton)
                                    widgets.reload("store:${e.id}")
                                    refresh++
                                    pick = null
                                }
                            }
                            // Gezeigt wird die neue Version samt Rechten; dann auch die neue anlegen (Ashleys Fund).
                            // Eine Datei pro Widget: die schon liegenden Kacheln bekommen sie mit.
                            val newer = p is Pick.Store && update && client.installedSha(p.e.id) != p.e.sha256
                            OutlineButton(if (newer) "aktualisieren + dazulegen" else if (update) "dazulegen" else "hinzufügen") {
                                val src = source ?: return@OutlineButton
                                val entry = when (p) {
                                    is Pick.Local -> p.e
                                    is Pick.Store -> {
                                        if (!client.isInstalled(p.e.id) || newer) {
                                            client.install(p.e, src)
                                            if (newer) widgets.reload("store:${p.e.id}")
                                        }
                                        CatalogEntry("store:${p.e.id}", p.e.name, src, bundled = false, fromStore = true)
                                    }
                                }
                                val size = r.optJSONArray("size")
                                val w = size?.optDouble(0, 2.0)?.toInt() ?: 2
                                val h = size?.optDouble(1, 2.0)?.toInt() ?: 2
                                onDone(widgets.add(entry, w, h, page, GRID_COLS, rows))
                            }
                            OutlineButton("zurück") { pick = null }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.StoreList(result: StoreClient.Result?, client: StoreClient, installedTick: Int, onPick: (StoreEntry) -> Unit, onRetry: () -> Unit) {
    when {
        result == null -> Text("lade store…", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
        result.entries.isEmpty() -> {
            Text("store nicht erreichbar: ${result.error ?: "leer"}", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
            OutlineButton("nochmal", onClick = onRetry)
        }
        else -> {
            if (result.offline) Text("offline, letzter stand", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(result.entries, key = { it.id }) { e ->
                    val sha = remember(e.id, result, installedTick) { client.installedSha(e.id) }
                    Column(Modifier.fillMaxWidth().clickable { onPick(e) }.padding(vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.name, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text("${e.w}×${e.h}", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                            when {
                                sha == null -> {}
                                sha != e.sha256 -> Text("  update", color = Palette.pink, fontFamily = Mono, fontSize = 11.sp)
                                else -> Text("  da", color = Palette.violet, fontFamily = Mono, fontSize = 11.sp)
                            }
                        }
                        if (e.description.isNotEmpty()) Text(e.description, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 2)
                    }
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
