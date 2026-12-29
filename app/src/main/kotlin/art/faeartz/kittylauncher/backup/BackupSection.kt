package art.faeartz.kittylauncher.backup

import art.faeartz.kittylauncher.ui.tr
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private fun at(ms: Long) = WHEN.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

private class Opened(val backup: Backup, val wishes: List<Backups.Wish>)

/** Die Einstellungsseite "backup". [toggle] zeichnet einen Schalter wie auf den anderen Seiten. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupSection(app: KittyApp, section: @Composable (String) -> Unit, toggle: @Composable (String, String, Boolean, (Boolean) -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Opened?>(null) }
    var trust by remember { mutableStateOf(false) }
    val undoable = remember { app.backups.restoredAt }

    fun work(f: suspend () -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            said = try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { e.message ?: tr("that did not work") }
            busy = false
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) work { app.backups.save(uri); tr("saved") }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) work { val b = app.backups.open(uri); trust = false; opened = Opened(b, app.backups.wishes(b)); null }
    }

    val o = opened
    if (o != null) {
        val b = o.backup
        Note(tr("saved {} with kittylauncher {}", at(b.created), b.app), Palette.lilac)
        Note(listOfNotNull(tr("settings and favorites"), count(b.placements.size, tr("widget"), tr("widgets")), b.cats.takeIf { it > 0 }?.let { count(it, tr("cat"), tr("cats")) },
            tr("background picture").takeIf { Backup.PICTURE in b.files }, tr("icon packs").takeIf { b.files.keys.any { it.startsWith("icons/") } }).joinToString(" · "), Palette.foreground)
        // Startet erst auf Antippen, soll aber vorher zu sehen sein
        val commands = b.placements.filter { it.widget == art.faeartz.kittylauncher.terminal.TileTerminals.WIDGET }.mapNotNull { p ->
            (b.prefs["owl"]?.get("values:${p.instance}") as? String)?.let { org.json.JSONObject(it).optString("command") }?.ifBlank { null }
        }
        if (commands.isNotEmpty()) Note(tr("terminal tiles run when you tap them: ") + commands.joinToString(", ") { it.take(120) })
        if (o.wishes.isNotEmpty()) {
            section(tr("widgets that are new on this phone"))
            for (w in o.wishes) { Note(w.name, Palette.foreground); Note(w.wants) }
            toggle(tr("allow all of this"), tr("only for backups you made yourself. off = you allow it later, per widget"), trust) { trust = it }
        }
        section(tr("restore"))
        Note(tr("this replaces your settings, favorites and widgets{}. the launcher restarts and closes running linux programs. you can go back afterwards.", if (b.cats > 0) tr(", and your cats") else ""))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(if (busy) tr("restoring …") else tr("restore")) { work { app.backups.restore(b, trust); null } }
            OutlineButton(tr("cancel"), Palette.dim) { if (!busy) { opened = null; said = null } }
        }
    } else {
        Note(tr("one file with your settings, favorites, widgets, notes, cats, pixel icon packs and background picture. it is not encrypted, so keep it somewhere private."))
        Note(tr("not in it: passwords, what you allowed linux and agents to do, and the files inside linux."))
        // Bricht um, statt auf schmalen Bildschirmen abzuschneiden
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(tr("save a backup")) { if (!busy) runCatching { save.launch("kittylauncher-backup-${LocalDate.now()}.zip") }.onFailure { said = tr("no app for files found") } }
            // Manche Dateianbieter kennen den Typ der Zip nicht
            OutlineButton(tr("restore a backup")) { if (!busy) runCatching { pick.launch(arrayOf("*/*")) }.onFailure { said = tr("no app for files found") } }
        }
        if (undoable != null) {
            section(tr("last restore"))
            Note(tr("{}. going back brings everything as it was before, and drops what you changed since. the launcher restarts and closes running linux programs.", at(undoable)))
            Box(Modifier.padding(top = 12.dp)) { OutlineButton(tr("go back")) { work { app.backups.undo(); null } } }
        }
    }
    said?.let { Note(it, Palette.pink) }
}

@Composable private fun Note(text: String, color: Color = Palette.dim) =
    Text(text, color = color, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
