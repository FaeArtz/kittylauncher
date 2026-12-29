package art.faeartz.kittylauncher.icons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.apps.openElsewhere
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Geladene Pixel-Packs zur Auswahl, darunter der Store und der Weg für eigene. */
@Composable
fun IconStoreSection(app: KittyApp, choose: (String?) -> Unit, choice: @Composable (String, String?, Boolean, () -> Unit) -> Unit, link: @Composable (String, () -> Unit) -> Unit) {
    val context = LocalContext.current
    val store = app.apps.iconStore
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<List<IconStore.Saved>>(emptyList()) }
    var read by remember { mutableStateOf(false) }
    var shelf by remember { mutableStateOf<List<IconEntry>?>(null) }
    val loaded = remember { mutableStateMapOf<String, Pair<String, PixelPack>>() }
    var open by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    /** Alles mit Dateien und Netz läuft daneben; was schiefgeht, steht danach auf der Seite. */
    fun work(what: suspend () -> Unit) {
        scope.launch {
            note = null
            try { what(); saved = withContext(Dispatchers.IO) { store.saved() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { note = e.message ?: tr("that did not work") }
        }
    }
    fun use(id: String) = choose(IconStore.PREFIX + id)
    fun remove(id: String) = work {
        withContext(Dispatchers.IO) { store.delete(id) }
        if (app.prefs.iconPack == IconStore.PREFIX + id) choose(null)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) work {
            use(withContext(Dispatchers.IO) {
                val data = context.contentResolver.openInputStream(uri)!!.use { it.readNBytesUpTo(PixelPack.MAX_BYTES + 1) }
                store.import(data.toString(Charsets.UTF_8))
            })
        }
    }
    LaunchedEffect(Unit) { work {} }
    LaunchedEffect(saved) { if (saved.isNotEmpty()) read = true else { kotlinx.coroutines.delay(500); read = true } }
    // Gewählt, aber nicht mehr da: sonst stünde hier gar nichts als gewählt
    app.prefs.iconPack?.takeIf { read && it.startsWith(IconStore.PREFIX) }?.removePrefix(IconStore.PREFIX)?.let { id ->
        if (saved.none { it.id == id }) choice(id.removePrefix(IconStore.OWN), tr("not installed right now"), true) {}
    }

    for (s in saved) {
        choice(s.pack.name, if (s.own) tr("{} pixel icons, from your phone", s.pack.size) else tr("{} pixel icons", s.pack.size), app.prefs.iconPack == IconStore.PREFIX + s.id) { use(s.id) }
        Row(Modifier.padding(start = 18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (s.own) Small(tr("send to the store")) {
                store.text(s.id)?.let { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(s.pack.name, it)) }
                note = tr("copied. paste it into the page that opens, github does the rest.")
                context.openElsewhere(Intent(Intent.ACTION_VIEW, Uri.parse(IconStore.upload(s.id))))
            }
            Small(tr("remove")) { remove(s.id) }
        }
    }
    link(if (open) tr("close the icon store") else tr("icon store: pixel icons people made")) {
        open = !open
        if (open && shelf == null) work { shelf = store.catalog() }
    }
    if (open) shelf?.forEach { e ->
        LaunchedEffect(e.sha256) { runCatching { loaded[e.id] = store.download(e) } }
        val have = saved.firstOrNull { it.id == e.id }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(e.name, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
            Text(listOf(tr("{} icons", e.icons), tr("by {}", e.author), e.license, e.about).filter { it.isNotBlank() }.joinToString(" · "), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            loaded[e.id]?.second?.let { p -> Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (n in p.names.take(7)) PixelImage(p, n) } }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (have?.sha256 != e.sha256) Small(if (have == null) tr("get") else tr("update to {}", e.version)) {
                    work { (loaded[e.id] ?: store.download(e)).let { withContext(Dispatchers.IO) { store.save(e.id, it.first) } }; use(e.id) }
                } else Text(tr("you have this one"), color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
            }
        }
    }
    if (open && shelf?.isEmpty() == true) Text(tr("nothing here yet."), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
    link(tr("use my own icon file")) { runCatching { pick.launch("text/*") }.onFailure { note = tr("no app here can pick a file") } }
    link(tr("how to draw your own")) { context.openElsewhere(Intent(Intent.ACTION_VIEW, Uri.parse(IconStore.HELP))) }
    note?.let { Text(it, color = Palette.pink, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp)) }
}

private fun java.io.InputStream.readNBytesUpTo(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < max) { val n = read(buf, 0, minOf(buf.size, max - out.size())); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}

@Composable private fun Small(label: String, go: () -> Unit) =
    Text(label, color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.clickable(onClick = go).padding(vertical = 6.dp))

/** Ein Icon aus einem Pack, Kästchen für Kästchen. */
@Composable private fun PixelImage(pack: PixelPack, name: String) {
    val p = remember(pack, name) { pack.find(null, name)!!.draw(pack.style, art.faeartz.kittylauncher.apps.Group.Other) }
    Canvas(Modifier.size(34.dp)) {
        val s = size.width / p.size
        for (y in 0 until p.size) for (x in 0 until p.size) if (p[x, y] != 0) drawRect(Color(p[x, y]), Offset(x * s, y * s), Size(s + 0.5f, s + 0.5f))
    }
}
