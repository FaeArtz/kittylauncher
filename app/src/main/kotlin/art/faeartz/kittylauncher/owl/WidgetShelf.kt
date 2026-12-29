package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Dieselbe Form wie die Rechte eines OWL-Widgets. */
private fun NativeWidget.info(): JSONObject = JSONObject().put("description", about).put("size", JSONArray(listOf(w, h)))
    .put("commands", JSONArray(commands)).put("actions", JSONArray(actions))

private sealed interface Pick {
    data class Local(val e: CatalogEntry) : Pick
    data class Store(val e: StoreEntry) : Pick
}

/**
 * Regal → Rechte ansehen → hinzufügen. Nichts wird gestartet, bevor man bestätigt. Aus dem Store wird erst
 * geladen und geprüft, die Rechte rechnet die App dann selbst aus dem Quelltext.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetShelf(app: KittyApp, page: Int, rows: Int, onImport: () -> Unit, onAsk: (String) -> Unit, onDone: (Placement?) -> Unit) {
    val widgets = app.widgets
    val client = widgets.storeClient
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<CatalogEntry>?>(null) }
    var store by remember { mutableStateOf<StoreClient.Result?>(null) }
    var pick by remember { mutableStateOf<Pick?>(null) }
    var source by remember { mutableStateOf<String?>(null) }
    var rights by remember { mutableStateOf<JSONObject?>(null) }
    var added by remember { mutableStateOf<JSONObject?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Shelf.ALL) }
    // Beim Zurückkommen aus den Details steht das Regal noch da, wo es war, und die Bilder sind schon da
    val scroll = rememberLazyStaggeredGridState()
    val pictures = remember { mutableStateMapOf<String, ImageBitmap>() }
    // Auch nach einem Import: der läuft in der Dateiauswahl, während das Regal offen bleibt
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    var linux by remember { mutableStateOf(emptySet<String>()) }
    // Vor dem Merken gelesen: neu bleibt neu, bis man das Regal schließt
    val seen = remember { client.seen }
    var noLinux by rememberSaveable { mutableStateOf(!app.proot.installed) }
    LaunchedEffect(refresh) {
        val all = withContext(Dispatchers.IO) { widgets.catalog.entries() }
        linux = all.filter { it.source.isNotEmpty() && Shelf.needsLinux(widgets.rights(it.source)) }.map { it.id }.toSet()
        entries = all
    }
    LaunchedEffect(Unit) { store = client.catalog() }
    LaunchedEffect(store) { store?.takeIf { !it.offline && it.entries.isNotEmpty() }?.let { r -> client.seen = r.entries.map { it.id }.toSet() } }
    LaunchedEffect(query, filter, noLinux) { scroll.scrollToItem(0) }
    LaunchedEffect(pick) {
        source = null; rights = null; added = null; problem = null
        when (val p = pick) {
            null -> {}
            is Pick.Local -> { source = p.e.source; rights = NativeWidget.of(p.e.id)?.info() ?: widgets.rights(p.e.source) }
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
    val shelf = remember(entries, store, refresh, linux) {
        // Erst mit den eingebauten: kämen sie nach denen aus dem Store, stünde das Regal mitten in der Liste
        entries?.let { Shelf.of(it, store?.entries.orEmpty(), linux, seen, client::installedSha) }.orEmpty()
    }
    var apps by remember { mutableStateOf(false) }
    var describe by rememberSaveable { mutableStateOf(false) }
    val activity = LocalContext.current.activity()
    BackHandler { if (describe) describe = false else if (apps) apps = false else if (pick != null) pick = null else onDone(null) }
    // Kein Dialog: dessen Fenster sitzt unter der Statusleiste und ragt dafür unten aus dem Bild
    Box(Modifier.fillMaxSize().background(Palette.background).pointerInput(Unit) { detectTapGestures {} }) {
        Column(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val p = pick
            val r = rights
            if (describe) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("‹", color = Palette.pink, fontFamily = Mono, fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = tr("back") }.clickable { describe = false }.padding(end = 14.dp, top = 2.dp, bottom = 2.dp))
                    Text(tr("a new widget"), color = Palette.lilac, fontFamily = Mono, fontSize = 20.sp)
                }
                DescribeWidget(app, Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { onAsk(it) }
            } else if (apps) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("‹", color = Palette.pink, fontFamily = Mono, fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = tr("back") }.clickable { apps = false }.padding(end = 14.dp, top = 2.dp, bottom = 2.dp))
                    Text(tr("from your apps"), color = Palette.lilac, fontFamily = Mono, fontSize = 20.sp)
                }
                SearchField(query) { query = it }
                AndroidWidgetList(app, query, Modifier.weight(1f).fillMaxWidth()) { e -> if (activity != null) app.androidWidgets.add(activity, e, page, rows) { onDone(null) } }
            } else if (p == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("widgets"), color = Palette.lilac, fontFamily = Mono, fontSize = 20.sp, modifier = Modifier.weight(1f))
                    Text(tr("import .owl"), color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onImport).padding(10.dp))
                    Text("×", color = Palette.pink, fontFamily = Mono, fontSize = 22.sp, modifier = Modifier.semantics { contentDescription = tr("close") }.clickable { onDone(null) }.padding(horizontal = 10.dp, vertical = 4.dp))
                }
                SearchField(query) { query = it }
                Text(tr("→ widgets from your android apps"), color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clickable { query = ""; apps = true }.padding(vertical = 6.dp))
                Text(tr("→ describe one, your agent builds it"), color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clickable { describe = true }.padding(vertical = 6.dp))
                if (activity != null) Text(tr("→ pixel icons for your apps"), color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clickable {
                    onDone(null)
                    activity.startActivity(art.faeartz.kittylauncher.apps.SettingsActivity.intent(activity, art.faeartz.kittylauncher.apps.SettingsPage.COLORS))
                }.padding(vertical = 6.dp))
                val filters = remember(shelf) { Shelf.filters(shelf) }
                if (filter !in filters) filter = Shelf.ALL
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (shelf.any { it.needsLinux }) Text((if (noLinux) "✓ " else "") + tr("without linux"), color = if (noLinux) Palette.background else Palette.cyan, fontFamily = Mono, fontSize = 13.sp,
                        modifier = Modifier.background(if (noLinux) Palette.cyan else Palette.surfaceHigh, RoundedCornerShape(8.dp))
                            .toggleable(noLinux, role = androidx.compose.ui.semantics.Role.Switch) { noLinux = it }.padding(horizontal = 12.dp, vertical = 7.dp))
                    for (f in filters) Text("${tr(f)} ${Shelf.find(shelf, "", f, noLinux).size}", color = if (f == filter) Palette.background else Palette.foreground, fontFamily = Mono, fontSize = 13.sp,
                        modifier = Modifier.background(if (f == filter) Palette.pink else Palette.surfaceHigh, RoundedCornerShape(8.dp))
                            .clickable { filter = f }.padding(horizontal = 12.dp, vertical = 7.dp))
                }
                val shown = remember(shelf, query, filter, noLinux) { Shelf.find(shelf, query, filter, noLinux) }
                LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(150.dp), Modifier.weight(1f).fillMaxWidth(), state = scroll,
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalItemSpacing = 16.dp, contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(shown, key = { it.key }) { item ->
                        ShelfCard(item, client, pictures) { pick = item.store?.let { Pick.Store(it) } ?: Pick.Local(item.local!!) }
                    }
                    // Ohne Schlüssel: sonst hält sich die Liste an dieser Zeile fest und springt ans Ende, wenn Widgets davor dazukommen
                    item(span = StaggeredGridItemSpan.FullLine) {
                        val res = store
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                res == null -> Text(tr("loading store…"), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                                res.entries.isEmpty() || res.offline -> {
                                    Text(if (res.offline) tr("offline, last known store") else tr("can't reach the store: {}", res.error ?: tr("empty")),
                                        color = if (res.offline) Palette.dim else Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                                    OutlineButton(tr("try again")) { store = null; scope.launch { store = client.catalog() } }
                                }
                            }
                            if (shown.isEmpty() && entries != null && res != null) Text(tr("nothing found"), color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
                        }
                    }
                }
            } else {
                val item = shelf.firstOrNull { if (p is Pick.Store) it.store?.id == p.e.id else it.local?.id == (p as Pick.Local).e.id }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("‹", color = Palette.pink, fontFamily = Mono, fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = tr("back") }.clickable { pick = null }.padding(end = 14.dp, top = 2.dp, bottom = 2.dp))
                    Text(when (p) { is Pick.Local -> p.e.title; is Pick.Store -> p.e.name }, color = Palette.lilac, fontFamily = Mono, fontSize = 20.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // So groß, wie die Kachel nachher auf der Seite steht
                    if (item != null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Picture(item, client, pictures, Modifier.widthIn(max = 480.dp).fillMaxWidth(item.w.coerceAtMost(GRID_COLS) / GRID_COLS.toFloat()))
                    }
                    if (p is Pick.Store) {
                        Text(listOf(p.e.author.ifBlank { null }?.let { tr("by {}", it) }, "v${p.e.version}", p.e.license.ifBlank { null }, "${p.e.w}×${p.e.h}").filterNotNull().joinToString(" · "),
                            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    }
                    when {
                        problem != null -> {
                            Text(tr("not possible: {}", problem), color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                            OutlineButton(tr("back")) { pick = null }
                        }
                        r == null -> Text(if (p is Pick.Store) tr("loading and checking…") else "…", color = Palette.dim, fontFamily = Mono)
                        r.has("error") -> {
                            Text(tr("can't be loaded: line {}: {}", r.optInt("line"), r.optString("error")), color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                            OutlineButton(tr("back")) { pick = null }
                        }
                        else -> {
                            r.optString("description").takeIf { it.isNotEmpty() }?.let { Text(tr(it), color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp) }
                            val extra = added
                            if (extra != null && extra.length() > 0) {
                                Text(tr("new in this version:"), color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                                Rights(extra)
                                Text(tr("already before:"), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                            }
                            Rights(r)
                        }
                    }
                }
                val fine = r != null && problem == null && !r.has("error")
                // Was man importiert hat, muss man auch loswerden, gerade wenn es kaputt ist
                val drop: @Composable (String) -> Unit = { id ->
                    val tiles = widgets.placements.value.count { it.widget == id }
                    OutlineButton(if (tiles == 1) tr("uninstall (1 tile)") else if (tiles > 1) tr("uninstall ({} tiles)", tiles) else tr("uninstall"), Palette.dim) {
                        widgets.uninstall(id)
                        refresh++
                        pick = null
                    }
                }
                val mine = (p as? Pick.Local)?.e?.id?.takeIf { it.startsWith("file:") }
                if (!fine && mine != null) drop(mine)
                if (fine) {
                    val update = p is Pick.Store && client.isInstalled(p.e.id)
                    // Gezeigt wird die neue Version samt Rechten; dann auch die neue anlegen (Ashleys Fund).
                    // Eine Datei pro Widget: die schon liegenden Kacheln bekommen sie mit.
                    val newer = p is Pick.Store && update && client.installedSha(p.e.id) != p.e.sha256
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (mine != null) drop(mine)
                        if (update) {
                            drop("store:${(p as Pick.Store).e.id}")
                            if (newer) OutlineButton(tr("update")) {
                                val e = (p as Pick.Store).e
                                client.install(e, source ?: return@OutlineButton)
                                widgets.reload("store:${e.id}")
                                refresh++
                                pick = null
                            }
                        }
                        OutlineButton(if (newer) tr("update + add another") else if (update) tr("add another") else tr("add")) {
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
                        OutlineButton(tr("back")) { pick = null }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().frame(strong = true, corner = 10.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("❯ ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
        BasicTextField(query, onQuery, Modifier.weight(1f).padding(vertical = 11.dp), singleLine = true,
            textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp), cursorBrush = SolidColor(Palette.pink),
            decorationBox = { inner -> if (query.isEmpty()) Text(tr("search widgets…"), color = Palette.dim, fontFamily = Mono, fontSize = 15.sp); inner() })
        if (query.isNotEmpty()) Text("×", color = Palette.dim, fontFamily = Mono, fontSize = 18.sp,
            modifier = Modifier.semantics { contentDescription = tr("clear") }.clickable { onQuery("") }.padding(8.dp))
    }
}

@Composable
private fun ShelfCard(item: ShelfItem, client: StoreClient, pictures: MutableMap<String, ImageBitmap>, onPick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onPick)) {
        Picture(item, client, pictures, Modifier.fillMaxWidth())
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.name, color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (item.fresh) Text(tr("new "), color = Palette.pink, fontFamily = Mono, fontSize = 10.sp)
            when (item.state) {
                ShelfItem.State.UPDATE -> Text(tr("update"), color = Palette.pink, fontFamily = Mono, fontSize = 10.sp)
                ShelfItem.State.INSTALLED -> Text(tr("installed"), color = Palette.violet, fontFamily = Mono, fontSize = 10.sp)
                ShelfItem.State.IMPORTED -> Text(tr("imported"), color = Palette.violet, fontFamily = Mono, fontSize = 10.sp)
                else -> Text("${item.w}×${item.h}", color = Palette.dim, fontFamily = Mono, fontSize = 10.sp)
            }
        }
        if (item.about.isNotEmpty()) Text(item.about, color = Palette.dim, fontFamily = Mono, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Bild der Kachel in ihrem Seitenverhältnis; solange es lädt oder fehlt, ein leerer Rahmen mit dem Namen. */
@Composable
private fun Picture(item: ShelfItem, client: StoreClient, pictures: MutableMap<String, ImageBitmap>, modifier: Modifier) {
    val context = LocalContext.current
    LaunchedEffect(item.key) {
        if (item.key !in pictures) (item.store?.let { client.preview(it) } ?: item.local?.let { withContext(Dispatchers.IO) { Shelf.picture(context, it.id) } })?.let { pictures[item.key] = it }
    }
    val b = pictures[item.key]
    Box(modifier.aspectRatio(item.w / item.h.toFloat()), contentAlignment = Alignment.Center) {
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Box(Modifier.fillMaxSize().frame(corner = 8.dp), contentAlignment = Alignment.Center) { Text(item.name, color = Palette.dim, fontFamily = Mono, fontSize = 12.sp, textAlign = TextAlign.Center) }
    }
}

/** Was das Widget darf, in Klartext. Leer = es zeigt nur an. */
@Composable
internal fun Rights(r: JSONObject) {
    fun list(k: String): List<String> = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    val groups = listOf(
        tr("runs in Arch") to list("commands"),
        tr("connects to") to list("hosts"),
        tr("shows web pages, which load what they want") to list("pages"),
        tr("reads files in Arch") to list("files"),
        tr("reads from the phone") to list("android"),
        tr("can trigger") to list("actions"),
    ).filter { it.second.isNotEmpty() }
    if (groups.isEmpty()) {
        Text(tr("this widget only displays things: no commands, no network, no files."), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
        return
    }
    Column(Modifier.border(1.dp, Palette.selection, RoundedCornerShape(6.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (title, items) ->
            Text(title, color = Palette.pink, fontFamily = Mono, fontSize = 12.sp)
            items.forEach { Text("  $it", color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, maxLines = 3) }
        }
    }
}
