package art.faeartz.kittylauncher.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.linux.Proot
import art.faeartz.kittylauncher.purr.PurrFolders
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Dateien-Ansicht: Linux-Home, Handy-Speicher und freigegebene Ordner, mit Kopieren dazwischen. */
@OptIn(ExperimentalLayoutApi::class)
class FilesActivity : ComponentActivity() {
    private val app get() = application as KittyApp
    private val folders by lazy { PurrFolders(contentResolver) { app.purrPrefs.folders } }

    private class Place(val title: String, val about: String, val node: Node)
    private class Clip(val nodes: List<Node>, val cut: Boolean)
    private sealed interface Prompt {
        data object NewFolder : Prompt
        class Rename(val node: Node) : Prompt
        class Delete(val nodes: List<Node>) : Prompt
    }

    /** Weg vom Ort bis hierher; leer = Übersicht der Orte. */
    private var path by mutableStateOf<List<Node>>(emptyList())
    private var placeTitle by mutableStateOf("")
    private var marked by mutableStateOf<Set<String>>(emptySet())
    private var clip by mutableStateOf<Clip?>(null)
    private var prompt by mutableStateOf<Prompt?>(null)
    private var busy by mutableStateOf<String?>(null)
    private var tick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        setContent { Screen() }
    }

    override fun onResume() { super.onResume(); tick++ }

    private fun places(): List<Place> = buildList {
        if (app.proot.installed) {
            val root = app.proot.rootfs
            add(Place("linux", "~ (${app.proot.home})", LocalNode(File(root, app.proot.home.removePrefix("/")), root)))
        }
        val all = app.handy.allFilesGranted()
        add(Place("handy", if (all) "ganzer speicher" else "nur was linux dort angelegt hat (mehr: einstellungen → handy-dateien)", LocalNode(File(Proot.SDCARD))))
        for (name in app.purrPrefs.folders.keys) folders.root(name)?.let { add(Place(name, "freigegebener ordner", SafNode(contentResolver, folders, it))) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /** Läuft im App-Scope: Drehen oder Weggehen bricht kein Kopieren ab. */
    private fun work(label: String, block: suspend () -> String?) {
        if (busy != null) return
        busy = label
        marked = emptySet()
        app.scope.launch(Dispatchers.IO) {
            val msg = try { block() } catch (e: Exception) { "ging nicht: ${e.message ?: e.javaClass.simpleName}" }
            withContext(Dispatchers.Main) { busy = null; tick++; msg?.let(::toast) }
        }
    }

    private fun up() {
        when {
            prompt != null -> prompt = null
            marked.isNotEmpty() -> marked = emptySet()
            else -> path = path.dropLast(1)
        }
    }

    @Composable private fun Screen() {
        BackHandler(path.isNotEmpty() || prompt != null || marked.isNotEmpty()) { up() }
        Column(Modifier.fillMaxSize().background(Palette.background).systemBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            val here = path.lastOrNull()
            Text(if (here == null) "dateien" else (listOf(placeTitle) + path.drop(1).map { it.name }).joinToString("/"),
                color = Palette.lilac, fontFamily = Mono, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 12.dp))
            Box(Modifier.weight(1f)) { if (here == null) Places() else Listing(here) }
            Bottom(here)
        }
    }

    @Composable private fun Places() {
        val list = remember(tick) { places() }
        LazyColumn { items(list) { p ->
            Column(Modifier.fillMaxWidth().clickable { placeTitle = p.title; path = listOf(p.node) }.padding(vertical = 12.dp)) {
                Text("▸ ${p.title}", color = Palette.pink, fontFamily = Mono, fontSize = 17.sp)
                Text(p.about, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            }
        } }
    }

    private var shown by mutableStateOf<List<Node>>(emptyList())

    @OptIn(ExperimentalFoundationApi::class)
    @Composable private fun Listing(here: Node) {
        var problem by remember { mutableStateOf<String?>(null) }
        var loaded by remember { mutableStateOf<Node?>(null) }
        LaunchedEffect(here, tick) {
            if (loaded !== here) shown = emptyList()
            val r = withContext(Dispatchers.IO) {
                runCatching { here.children().sortedWith(compareBy<Node>({ !it.dir }, { it.name.startsWith(".") }, { it.name.lowercase() })) }
            }
            shown = r.getOrDefault(emptyList())
            problem = r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
            loaded = here
        }
        if (loaded === here && shown.isEmpty()) {
            Text(problem ?: "leer", color = if (problem != null) Palette.hotPink else Palette.dim, fontFamily = Mono, fontSize = 13.sp)
            return
        }
        LazyColumn(Modifier.fillMaxSize()) { items(shown, key = { it.name }) { n ->
            val on = n.name in marked
            Row(
                Modifier.fillMaxWidth().background(if (on) Palette.selection else Palette.background, RoundedCornerShape(6.dp))
                    .combinedClickable(
                        onClick = { if (marked.isNotEmpty()) toggle(n) else if (n.dir) path = path + n else open(n) },
                        onLongClick = { toggle(n) },
                    ).padding(horizontal = 6.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (on) "✓ " else if (n.dir) "▸ " else "  ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
                Text(n.name + (if (n.link) " ↗" else ""), color = if (n.dir) Palette.lilac else Palette.foreground, fontFamily = Mono, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!n.dir) Text(Formatter.formatShortFileSize(this@FilesActivity, n.size) + "\n" +
                    (if (n.modified > 0) DateUtils.formatDateTime(this@FilesActivity, n.modified, DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_DATE) else ""),
                    color = Palette.dim, fontFamily = Mono, fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        } }
    }

    private fun toggle(n: Node) { marked = if (n.name in marked) marked - n.name else marked + n.name }

    @Composable private fun Bottom(here: Node?) {
        val picked = shown.filter { it.name in marked }
        val b = busy; val p = prompt; val c = clip
        Column(Modifier.padding(vertical = 10.dp)) {
            when {
                b != null -> Text(b, color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                here == null -> if (c != null) Text("${c.nodes.size} gemerkt: ziel öffnen, dann einfügen", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                p is Prompt.Delete -> {
                    val what = if (p.nodes.size == 1) "\"${p.nodes[0].name}\"" else "${p.nodes.size} einträge"
                    Text("$what endgültig löschen?" + (if (p.nodes.any { it.dir && !it.link }) " ordner samt inhalt." else ""),
                        color = Palette.hotPink, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    Buttons {
                        OutlineButton("löschen", Palette.hotPink) { prompt = null; work("lösche …") { p.nodes.forEach { it.delete() }; null } }
                        OutlineButton("abbrechen", Palette.dim) { prompt = null }
                    }
                }
                p != null -> NamePrompt(here, p)
                picked.isNotEmpty() -> Buttons {
                    OutlineButton("kopieren") { clip = Clip(picked, false); marked = emptySet() }
                    OutlineButton("ausschneiden") { clip = Clip(picked, true); marked = emptySet() }
                    if (picked.size == 1) OutlineButton("umbenennen", Palette.lilac) { prompt = Prompt.Rename(picked[0]) }
                    if (picked.none { it.dir }) OutlineButton("teilen", Palette.lilac) { share(picked) }
                    OutlineButton("löschen", Palette.hotPink) { prompt = Prompt.Delete(picked) }
                }
                c != null -> Buttons {
                    OutlineButton(if (c.cut) "${c.nodes.size} hierher verschieben" else "${c.nodes.size} hier einfügen") { paste(c, here) }
                    OutlineButton("abbrechen", Palette.dim) { clip = null }
                }
                else -> Buttons { OutlineButton("neuer ordner", Palette.dim) { prompt = Prompt.NewFolder } }
            }
        }
    }

    // Umbrechen statt seitlich scrollen: "löschen" und "teilen" wären sonst nicht zu sehen
    @Composable private fun Buttons(content: @Composable FlowRowScope.() -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

    @Composable private fun NamePrompt(here: Node, p: Prompt) {
        val start = (p as? Prompt.Rename)?.node?.name.orEmpty()
        // Beim Umbenennen den Namen ohne Endung markieren
        var text by remember(p) { mutableStateOf(TextFieldValue(start, TextRange(0, start.lastIndexOf('.').takeIf { it > 0 } ?: start.length))) }
        val focus = remember { FocusRequester() }
        LaunchedEffect(p) { focus.requestFocus() }
        val problem = FileOps.nameProblem(text.text) ?: if (text.text != start && shown.any { it.name == text.text }) "gibt es schon" else null
        Text(if (p is Prompt.Rename) "umbenennen" else "neuer ordner", color = Palette.pink, fontFamily = Mono, fontSize = 13.sp)
        BasicTextField(text, { text = it }, singleLine = true, cursorBrush = SolidColor(Palette.pink),
            textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 16.sp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(10.dp).focusRequester(focus))
        if (problem != null && text.text.isNotEmpty()) Text(problem, color = Palette.hotPink, fontFamily = Mono, fontSize = 11.sp)
        Buttons {
            OutlineButton("ok", if (problem == null) Palette.pink else Palette.dim) {
                if (problem != null) return@OutlineButton
                val name = text.text
                prompt = null
                if (name != start) work("…") { if (p is Prompt.Rename) p.node.rename(name) else here.mkdir(name); null }
            }
            OutlineButton("abbrechen", Palette.dim) { prompt = null }
        }
    }

    private fun paste(c: Clip, into: Node) {
        clip = null
        work("kopiere …") {
            var sum = FileOps.Copied(0, 0)
            for (n in c.nodes) sum += (if (c.cut) FileOps::move else FileOps::copy)(n, into) { f -> busy = "kopiere $f" }
            if (sum.skipped > 0) "${sum.skipped} link(s) ausgelassen" else null
        }
    }

    /** URI für andere Apps. Was der FileProvider nicht freigeben kann, geht als Kopie über den purr-Ordner. */
    private fun uriOf(n: Node): Uri {
        if (n is SafNode) return n.entry.uri
        val f = (n as LocalNode).target
        val authority = "$packageName.purr"
        return runCatching { FileProvider.getUriForFile(this, authority, f) }.getOrElse {
            val copy = FileNames.unique(app.purr.sharedDir("dateien"), n.name)
            f.copyTo(copy)
            FileProvider.getUriForFile(this, authority, copy)
        }
    }

    private fun withUris(nodes: List<Node>, go: (List<Uri>) -> Unit) {
        app.scope.launch(Dispatchers.IO) {
            val r = runCatching { nodes.map(::uriOf) }
            withContext(Dispatchers.Main) { r.onSuccess(go).onFailure { toast("ging nicht: ${it.message}") } }
        }
    }

    private fun open(n: Node) = withUris(listOf(n)) { (uri) ->
        val mime = PurrFolders.mimeOf(n.name).let { if (it == "application/octet-stream" && looksLikeText(n)) "text/plain" else it }
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) { toast("keine app für ${n.name}") }
    }

    /** Skripte und Konfigs haben oft keine bekannte Endung. */
    private fun looksLikeText(n: Node): Boolean = runCatching {
        n.input().use { i -> val b = ByteArray(1024); val len = i.read(b).coerceAtLeast(0); (0 until len).none { b[it] == 0.toByte() } }
    }.getOrDefault(false)

    private fun share(nodes: List<Node>) = withUris(nodes) { uris ->
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = nodes.map { PurrFolders.mimeOf(it.name) }.distinct().singleOrNull() ?: "*/*"
        send.clipData = ClipData.newUri(contentResolver, "dateien", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        marked = emptySet()
        startActivity(Intent.createChooser(send, null))
    }
}
