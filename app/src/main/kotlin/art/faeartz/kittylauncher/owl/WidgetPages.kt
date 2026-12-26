package art.faeartz.kittylauncher.owl

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
private val CATS_INFO: JSONObject get() = JSONObject()
    .put("description", "Pixel cats that show who is hungry: food, litter, medication, weight, vet, with history and reminders")
    .put("size", JSONArray(listOf(4, 2)))
    .put("actions", JSONArray(listOf("reminders (off until you switch them on)")))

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
    var tab by remember { mutableStateOf("built in") }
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
                    Text("add widget", color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    for (t in listOf("built in", "store")) {
                        Text(t, color = if (tab == t) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp,
                            modifier = Modifier.clickable { tab = t }.padding(vertical = 4.dp))
                    }
                }
                if (tab == "built in") {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(entries.orEmpty(), key = { it.id }) { e ->
                            Row(Modifier.fillMaxWidth().clickable { pick = Pick.Local(e) }.padding(vertical = 8.dp)) {
                                Text(e.title, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Text(if (e.bundled) "built in" else if (e.fromStore) "store" else "imported", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton("import .owl", onClick = onImport)
                        OutlineButton("cancel") { onDone(null) }
                    }
                } else {
                    StoreList(store, client, refresh, onPick = { pick = Pick.Store(it) }, onRetry = { store = null; scope.launch { store = client.catalog() } })
                    OutlineButton("cancel") { onDone(null) }
                }
            } else {
                val title = when (p) { is Pick.Local -> p.e.title; is Pick.Store -> p.e.name }
                Text(title, color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
                if (p is Pick.Store) {
                    Text(listOf(p.e.author.ifBlank { null }?.let { "by $it" }, "v${p.e.version}", p.e.license.ifBlank { null }).filterNotNull().joinToString(" · "),
                        color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                }
                if (p is Pick.Store && p.e.preview != null) {
                    // Höchstens so hoch, dass die Rechte darunter ohne Blättern zu sehen sind
                    StorePreviewImage(p.e, client, Modifier.fillMaxWidth().height(150.dp))
                }
                when {
                    problem != null -> {
                        Text("not possible: $problem", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                        OutlineButton("back") { pick = null }
                    }
                    r == null -> Text(if (p is Pick.Store) "loading and checking…" else "…", color = Palette.dim, fontFamily = Mono)
                    r.has("error") -> {
                        Text("can't be loaded: line ${r.optInt("line")}: ${r.optString("error")}", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                        OutlineButton("back") { pick = null }
                    }
                    else -> {
                        r.optString("description").takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp) }
                        val extra = added
                        if (extra != null && extra.length() > 0) {
                            Text("new in this version:", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                            Rights(extra)
                            Text("already before:", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                        }
                        Rights(r)
                        val update = p is Pick.Store && client.isInstalled(p.e.id)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (update) {
                                val e = (p as Pick.Store).e
                                val tiles = widgets.placements.value.count { it.widget == "store:${e.id}" }
                                OutlineButton(if (tiles > 0) "uninstall ($tiles tile${if (tiles == 1) "" else "s"})" else "uninstall", Palette.dim) {
                                    widgets.uninstallStore(e.id)
                                    refresh++
                                    pick = null
                                }
                                OutlineButton("update") {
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
                            OutlineButton(if (newer) "update + add another" else if (update) "add another" else "add") {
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
                            OutlineButton("back") { pick = null }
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
        result == null -> Text("loading store…", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
        result.entries.isEmpty() -> {
            Text("can't reach the store: ${result.error ?: "empty"}", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
            OutlineButton("try again", onClick = onRetry)
        }
        else -> {
            if (result.offline) Text("offline, last known state", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(result.entries, key = { it.id }) { e ->
                    val sha = remember(e.id, result, installedTick) { client.installedSha(e.id) }
                    Row(Modifier.fillMaxWidth().clickable { onPick(e) }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                    StorePreviewImage(e, client, Modifier.width(72.dp).height(54.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.name, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text("${e.w}×${e.h}", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                            when {
                                sha == null -> {}
                                sha != e.sha256 -> Text("  update", color = Palette.pink, fontFamily = Mono, fontSize = 11.sp)
                                else -> Text("  installed", color = Palette.violet, fontFamily = Mono, fontSize = 11.sp)
                            }
                        }
                        if (e.description.isNotEmpty()) Text(e.description, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 2)
                    }
                    }
                }
            }
        }
    }
}

/** Bild der Kachel; solange es lädt (oder wenn es fehlt), bleibt der Platz als leerer Rahmen. */
@Composable
private fun StorePreviewImage(e: StoreEntry, client: StoreClient, modifier: Modifier) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, e.id, e.preview) { value = client.preview(e) }
    Box(modifier, contentAlignment = Alignment.Center) {
        val b = image
        if (b == null) Box(Modifier.fillMaxSize().border(1.dp, Palette.selection, RoundedCornerShape(4.dp)))
        else androidx.compose.foundation.Image(b, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
    }
}

/** Was das Widget darf, in Klartext. Leer = es zeigt nur an. */
@Composable
private fun Rights(r: JSONObject) {
    fun list(k: String): List<String> = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    val groups = listOf(
        "runs in Arch" to list("commands"),
        "connects to" to list("hosts"),
        "shows web pages, which load what they want" to list("pages"),
        "reads files in Arch" to list("files"),
        "reads from the phone" to list("android"),
        "can trigger" to list("actions"),
    ).filter { it.second.isNotEmpty() }
    if (groups.isEmpty()) {
        Text("this widget only displays things: no commands, no network, no files.", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
        return
    }
    Column(Modifier.border(1.dp, Palette.selection, RoundedCornerShape(6.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (title, items) ->
            Text(title, color = Palette.pink, fontFamily = Mono, fontSize = 12.sp)
            items.forEach { Text("  $it", color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, maxLines = 3) }
        }
    }
}
