package art.faeartz.kittylauncher.apps

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.repeatOnLifecycle
import art.faeartz.kittylauncher.linux.Packages
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.PackagePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette

class SettingsActivity : ComponentActivity() {
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val app = application as KittyApp
        setContent {
            val p = app.prefs
            Column(
                Modifier.fillMaxSize().background(Palette.background).systemBarsPadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Text("einstellungen", color = Palette.lilac, fontFamily = Mono, fontSize = 22.sp, modifier = Modifier.padding(bottom = 16.dp))

                Section("aussehen")
                Toggle("app-icons zeigen", "aus = reine textliste im terminal-look", p.showIcons) { p.chooseIcons(it) }

                Section("agent")
                for (a in Agent.entries) Choice(a.label, a.about, p.agent == a) { p.chooseAgent(a) }
                Choice("jedes mal fragen", "keiner als standard", p.agent == null) { p.chooseAgent(null) }
                p.agent?.let { a ->
                    if (app.proot.installed) Link("${a.label} im arch neu installieren") {
                        startActivity(art.faeartz.kittylauncher.terminal.TerminalActivity.intent(this@SettingsActivity, null, a.label,
                            rootCommand = "echo '→ installiere ${a.label} neu…' && ${a.install}"))
                    }
                }

                Section("linux-tastatur")
                for ((id, label) in listOf("de" to "deutsch", "us" to "englisch (us)")) {
                    Choice(label, null, p.layout == id) {
                        p.chooseLayout(id)
                        runCatching { Native.waylandLayout(id) }
                    }
                }

                if (app.proot.installed) {
                    Section("linux-pakete")
                    LinuxPackages(app)
                }

                Section("termux")
                TermuxSection(app)

                // Aus der Rückfrage-Benachrichtigung: gleich dorthin blättern
                val handySpot = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                LaunchedEffect(Unit) {
                    if (intent.getBooleanExtra(SHOW_HANDY, false)) { kotlinx.coroutines.delay(300); handySpot.bringIntoView() }
                }
                Column(Modifier.bringIntoViewRequester(handySpot)) {
                    Section("handy-dateien im linux")
                    HandySection(app)
                }

                Section("purr (handy-befehl)")
                PurrSection(app)

                val updateSpot = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                LaunchedEffect(Unit) {
                    if (intent.getBooleanExtra(SHOW_UPDATE, false)) { kotlinx.coroutines.delay(300); updateSpot.bringIntoView() }
                }
                Column(Modifier.bringIntoViewRequester(updateSpot)) {
                    Section("updates")
                    UpdateSection(app)
                }

                Section("android")
                Link("standard-launcher wählen") { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                Link("begrüßung nochmal zeigen") {
                    p.showWelcomeAgain()
                    startActivity(Intent(this@SettingsActivity, art.faeartz.kittylauncher.HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
                Link("quellcode und lizenzen") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(art.faeartz.kittylauncher.update.Updates.REPO))) }
                }
                Text(Native.versionLine(), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 24.dp))
            }
        }
    }

    companion object {
        const val SHOW_HANDY = "handy"
        const val SHOW_UPDATE = "update"
    }

    @Composable private fun UpdateSection(app: KittyApp) {
        val u = app.updates
        Toggle("nach updates schauen", "einmal am tag bei github, installiert wird erst, wenn du tippst", u.auto) { u.chooseAuto(it) }
        val r = u.available
        if (r == null) Link("jetzt nachsehen") { u.checkNow() }
        else {
            Text("${r.tag} ist da (${r.size / 1_000_000} mb)", color = Palette.lilac, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
            if (r.notes.isNotEmpty()) Text(r.notes.take(1500), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
            Text("der launcher startet dabei neu, offene linux-programme werden beendet.", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            Link("installieren") { u.install() }
        }
        Text(listOfNotNull("installiert: ${u.current}", u.status).joinToString(" · "), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
    }

    /** Bereich, der nach der Android-Erlaubnis eingeschaltet werden soll. */
    private var purrPending: art.faeartz.kittylauncher.purr.Area? = null
    private var purrTick by mutableIntStateOf(0)
    private val askPurr = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        purrPending?.let {
            // Basis geht auch ohne Benachrichtigungen, nur "purr notify" dann nicht
            if (granted || it == art.faeartz.kittylauncher.purr.Area.BASIS) (application as KittyApp).purrPrefs.setArea(it, true)
            // Fragt Android nicht mehr (zweimal abgelehnt), passiert sonst sichtbar nichts
            if (!granted) android.widget.Toast.makeText(this, "android-erlaubnis fehlt: app-infos → berechtigungen", android.widget.Toast.LENGTH_LONG).show()
        }
        purrPending = null
        purrTick++
    }
    private val pickFolder = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        val pp = (application as KittyApp).purrPrefs
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        if (pp.folders.values.none { it == uri }) {
            pp.addFolder(art.faeartz.kittylauncher.purr.Purr.folderName(android.provider.DocumentsContract.getTreeDocumentId(uri), pp.folders.keys), uri)
        }
        val h = (application as KittyApp).handy
        if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) (application as KittyApp).scope.launch { h.syncNow() }
    }

    private fun purrPermission(a: art.faeartz.kittylauncher.purr.Area): String? = when (a) {
        art.faeartz.kittylauncher.purr.Area.BASIS -> if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.POST_NOTIFICATIONS else null
        art.faeartz.kittylauncher.purr.Area.LOCATION -> android.Manifest.permission.ACCESS_COARSE_LOCATION
        art.faeartz.kittylauncher.purr.Area.SENSORS -> android.Manifest.permission.ACTIVITY_RECOGNITION
        art.faeartz.kittylauncher.purr.Area.CALENDAR -> android.Manifest.permission.READ_CALENDAR
        art.faeartz.kittylauncher.purr.Area.CONTACTS -> android.Manifest.permission.READ_CONTACTS
        art.faeartz.kittylauncher.purr.Area.FILES -> null
    }

    /** purr: was Linux und Agents vom Handy dürfen. Alles aus, bis man es einschaltet. */
    @Composable private fun PurrSection(app: KittyApp) {
        val pp = app.purrPrefs
        @Suppress("UNUSED_EXPRESSION") purrTick
        Text("\"purr\" im linux gibt skripten und agents zugriff aufs handy (purr help zeigt alles). jeder bereich ist aus, bis du ihn einschaltest.",
            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        for (a in art.faeartz.kittylauncher.purr.Area.entries) {
            val perm = purrPermission(a)
            val granted = perm == null || androidx.core.content.ContextCompat.checkSelfPermission(this, perm) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val on = pp.allowed(a)
            val hint = a.about + (if (a == art.faeartz.kittylauncher.purr.Area.FILES) " (ordner unter handy-dateien)" else "") + when {
                on && !granted -> " · android-erlaubnis fehlt: aus- und wieder einschalten"
                else -> ""
            }
            Toggle(a.label, hint, on) { want ->
                if (want && !granted && perm != null) { purrPending = a; askPurr.launch(perm) }
                else pp.setArea(a, want)
            }
        }
    }

    private val askLegacyStorage = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { purrTick++; handyChanged() }

    override fun onResume() {
        super.onResume()
        // Zurück aus Androids "alle Dateien"-Seite: Recht neu prüfen, ~/handy anpassen
        purrTick++
        handyChanged()
    }

    private fun handyChanged() {
        val app = application as KittyApp
        app.scope.launch(Dispatchers.IO) { runCatching { app.handy.applyLinks() } }
    }

    /** Wie Handy-Dateien im Linux erscheinen, und welche Ordner freigegeben sind (auch für purr). */
    @Composable private fun HandySection(app: KittyApp) {
        val h = app.handy
        val pp = app.purrPrefs
        @Suppress("UNUSED_EXPRESSION") purrTick
        val scope = rememberCoroutineScope()
        Choice("aus", "/sdcard zeigt nur, was linux selbst dort anlegt (download, documents, pictures …)",
            h.mode == art.faeartz.kittylauncher.files.StorageMode.OFF) { h.choose(art.faeartz.kittylauncher.files.StorageMode.OFF) }
        Choice("einzelne ordner", "freigegebene ordner liegen als kopie in ~/handy/<ordner>, abgleich jede minute solange linux läuft. braucht den platz doppelt.",
            h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) { h.choose(art.faeartz.kittylauncher.files.StorageMode.FOLDERS) }
        val granted = h.allFilesGranted()
        Choice("ganzer speicher", "android-recht \"zugriff auf alle dateien\": ~/handy zeigt direkt auf /sdcard, ohne kopie" +
            if (h.mode == art.faeartz.kittylauncher.files.StorageMode.ALL && !granted) " · recht fehlt noch, tippen" else "",
            h.mode == art.faeartz.kittylauncher.files.StorageMode.ALL) {
            h.choose(art.faeartz.kittylauncher.files.StorageMode.ALL)
            if (!h.allFilesGranted()) {
                if (android.os.Build.VERSION.SDK_INT >= 30) runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:$packageName")))
                }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                else askLegacyStorage.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS || pp.allowed(art.faeartz.kittylauncher.purr.Area.FILES)) {
            Text("freigegebene ordner" + if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) " (in ~/handy und für purr)" else " (für purr)",
                color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            for ((name, uri) in pp.folders) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("[entfernen]", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.clickable {
                        runCatching { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        pp.removeFolder(name)
                    }.padding(6.dp))
                }
            }
            if (pp.folders.isEmpty()) Text("noch kein ordner freigegeben", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp))
            Box(Modifier.padding(start = 16.dp)) { Link("ordner freigeben") { pickFolder.launch(null) } }
            if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) {
                Text("entfernte ordner: die kopie in ~/handy bleibt liegen, wird aber nicht mehr abgeglichen.",
                    color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp))
                for ((name, q) in h.questions) {
                    Text("$name: ${q.text}. nichts wurde gelöscht.", color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                    Box(Modifier.padding(start = 16.dp)) {
                        Link("stimmt so, auch auf der anderen seite löschen (${q.count})") {
                            if (!h.running) scope.launch { h.syncNow(mapOf(name to art.faeartz.kittylauncher.files.FolderSync.Answer.Delete(q.count))) }
                        }
                    }
                    Box(Modifier.padding(start = 16.dp)) {
                        Link("nein, zurückholen") { if (!h.running) scope.launch { h.syncNow(mapOf(name to art.faeartz.kittylauncher.files.FolderSync.Answer.Restore)) } }
                    }
                }
                h.status?.let { Text(it, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp, top = 6.dp)) }
                Box(Modifier.padding(start = 16.dp)) {
                    Link(if (h.running) "gleicht ab …" else "jetzt abgleichen") { if (!h.running) scope.launch { h.syncNow() } }
                }
            }
        }
    }

    private var termuxTick by mutableIntStateOf(0)
    private val askTermux = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { termuxTick++ }

    /** Termux als zweites Linux: Status, Einrichtung, wo Agents laufen. Arch bleibt Standard. */
    @Composable private fun TermuxSection(app: KittyApp) {
        val t = app.termux
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { termuxTick++ } }
        val installed = remember(termuxTick) { t.installed }
        val permitted = remember(termuxTick) { t.permitted }
        var test by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        Text("termux kann neben dem arch laufen: \"tx befehl\" in der leiste, agents, widget-befehle und ~/.shortcuts im drawer.",
            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        Status(installed, "termux ist installiert", "termux fehlt (am besten von f-droid oder github, die play-version ist veraltet)")
        if (!installed) return
        Status(permitted, "darf befehle in termux ausführen", "berechtigung fehlt")
        if (!permitted) OutlineButton("berechtigung erlauben") { askTermux.launch(art.faeartz.kittylauncher.termux.Termux.PERMISSION) }
        Text("einmal in termux ausführen, damit termux befehle von kittylauncher annimmt:", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        Text(art.faeartz.kittylauncher.termux.Termux.SETUP_COMMAND, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("kopieren", Palette.dim) {
                getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                    android.content.ClipData.newPlainText("termux", art.faeartz.kittylauncher.termux.Termux.SETUP_COMMAND))
                android.widget.Toast.makeText(this@SettingsActivity, "kopiert", android.widget.Toast.LENGTH_SHORT).show()
            }
            OutlineButton("termux öffnen", Palette.dim) { t.openSession(this@SettingsActivity, null, "termux") }
        }
        if (permitted) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("verbindung testen") {
                    test = "…"
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { t.run("echo ok; uname -m", 10.0) }
                        test = if (r.code == 0 && r.out.startsWith("ok")) "✓ termux antwortet (${r.out.lines().getOrNull(1).orEmpty()})" else "✗ ${r.err.ifBlank { "code ${r.code}" }}"
                    }
                }
            }
            test?.let { Text(it, color = if (it.startsWith("✓")) Palette.lilac else Palette.hotPink, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        Text("agents laufen in", color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
        val p = app.prefs
        Choice("arch", "standard; claude code, opencode und codex laufen dort sicher", p.agentBackend == "arch") { p.chooseAgentBackend("arch") }
        Choice("termux", "fragt beim ersten mal, ob nodejs + agent installiert werden; nicht jeder agent läuft unter termux", p.agentBackend == "termux") { p.chooseAgentBackend("termux") }
    }

    @Composable private fun Status(ok: Boolean, yes: String, no: String) {
        Text(if (ok) "✓ $yes" else "✗ $no", color = if (ok) Palette.lilac else Palette.hotPink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
    }

    /** Haken = installiert. Ändern öffnet ein Terminal mit pacman bzw. kitty-aur; pacman fragt dort selbst nach. */
    @Composable private fun LinuxPackages(app: KittyApp) {
        val groups = app.packageGroups
        var installed by remember { mutableStateOf(emptySet<String>()) }
        var selected by remember { mutableStateOf(emptySet<String>()) }
        // Bei jedem Zurückkommen neu lesen: nach dem Terminal hat sich die Datenbank geändert
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        LaunchedEffect(owner) {
            owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                val now = withContext(Dispatchers.IO) { Packages.installed(app.proot.rootfs, groups) }
                installed = now
                selected = now
            }
        }
        Text("haken = installiert. abhaken entfernt das paket wieder.", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        PackagePicker(groups, selected, installed) { selected = it }
        val add = selected - installed
        val remove = installed - selected
        if (add.isNotEmpty() || remove.isNotEmpty()) {
            val summary = listOfNotNull(
                add.takeIf { it.isNotEmpty() }?.let { "+ " + it.sorted().joinToString(" ") },
                remove.takeIf { it.isNotEmpty() }?.let { "− " + it.sorted().joinToString(" ") },
            ).joinToString("\n")
            Text(summary, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("verwerfen", Palette.dim) { selected = installed }
                OutlineButton("im terminal anwenden") {
                    // Als root vor der Shell, mit frischer Datenbank (sonst 404 bei veralteten Paketen)
                    val command = "pacman -Sy && " + Packages.command(add, remove, groups, confirm = true)
                    startActivity(art.faeartz.kittylauncher.terminal.TerminalActivity.intent(this@SettingsActivity, null, "pakete", rootCommand = command))
                }
            }
        }
    }

    @Composable private fun Section(label: String) {
        Text(label, color = Palette.pink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
    }

    @Composable private fun Toggle(label: String, hint: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { set(!on) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                Text(hint, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            }
            Text(if (on) "[an]" else "[aus]", color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 15.sp)
        }
    }

    @Composable private fun Choice(label: String, hint: String?, selected: Boolean, pick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(vertical = 8.dp)) {
            Text(if (selected) "● " else "○ ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
            Column {
                Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                if (hint != null) Text(hint, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            }
        }
    }

    @Composable private fun Link(label: String, go: () -> Unit) {
        Text("→ $label", color = Palette.cyan, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable(onClick = go).padding(vertical = 10.dp))
    }
}
