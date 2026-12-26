package art.faeartz.kittylauncher.terminal

import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.linux.Bootstrap
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.launch

class TerminalActivity : art.faeartz.kittylauncher.keys.KittyActivity() {
    override val navigatesByGamepad get() = false
    companion object {
        /** Befehl, der in der Login-Shell zuerst läuft (z. B. ein Agent); danach bleibt die Shell offen. */
        const val EXTRA_COMMAND = "command"
        const val EXTRA_TITLE = "title"
        /** Läuft als root, bevor die Shell zum Benutzer wechselt (Installieren auch ohne sudo). */
        const val EXTRA_ROOT_COMMAND = "rootCommand"

        /** So viele Spalten müssen passen (btop & Co.), sonst wird die Schrift kleiner. */
        const val EXTRA_COLUMNS = "columns"

        /** Eigene Task pro Befehl, damit jeder Agent seine Karte in den Recents hat. */
        fun intent(context: android.content.Context, command: String? = null, title: String? = null, rootCommand: String? = null, columns: Int = 0): android.content.Intent =
            android.content.Intent(context, TerminalActivity::class.java).apply {
                if (command != null || rootCommand != null) {
                    putExtra(EXTRA_COMMAND, command)
                    putExtra(EXTRA_ROOT_COMMAND, rootCommand)
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_COLUMNS, columns)
                    data = android.net.Uri.parse("kitty://terminal/${System.nanoTime()}")
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_DOCUMENT or android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                }
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }

    private val app get() = application as KittyApp
    private var session: TerminalSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        intent.getStringExtra(EXTRA_TITLE)?.let { t ->
            title = t
            @Suppress("DEPRECATION") setTaskDescription(android.app.ActivityManager.TaskDescription(t))
        }
        setContent {
            val state by app.bootstrap.state.collectAsState()
            Box(Modifier.fillMaxSize().background(Palette.background).systemBarsPadding().imePadding()) {
                when (val s = state) {
                    Bootstrap.State.Done -> Terminal()
                    else -> Setup(s, onStart = { app.scope.launch { app.bootstrap.install() } }, onCancel = app.bootstrap::cancel)
                }
            }
        }
    }

    override fun onDestroy() {
        // Beim Drehen/Aufklappen bleibt die Activity (configChanges), echtes Schließen beendet die Shell.
        if (isFinishing) { session?.close(); session = null }
        super.onDestroy()
    }

    private val askNotifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    override fun onResume() {
        super.onResume()
        // Für "Linux läuft" und neue Fenster aus dem Hintergrund; ohne läuft alles, nur still
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startShell(view: TerminalView) {
        session?.close()
        // Foreground-Service: hält den Prozess am Leben und startet den Compositor (vor der Shell,
        // damit der Socket da ist, wenn jemand foot startet)
        art.faeartz.kittylauncher.wayland.LinuxService.start(this)
        app.proot.prepare()
        val command = intent.getStringExtra(EXTRA_COMMAND)
        session = TerminalSession.start(app.proot.shellArgv(command, intent.getStringExtra(EXTRA_ROOT_COMMAND)), app.proot.hostEnv(), app.proot.filesDir.path, view.rows(), view.cols())
        view.session = session
    }

    @Composable
    private fun Terminal() {
        var ctrl by remember { mutableStateOf(false) }
        var alt by remember { mutableStateOf(false) }
        var exited by remember { mutableStateOf<Int?>(null) }
        var view by remember { mutableStateOf<TerminalView?>(null) }

        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        TerminalView(ctx, app.prefs.termFont).also { v ->
                            v.setPadding(12, 8, 12, 8)
                            v.fitColumns = intent.getIntExtra(EXTRA_COLUMNS, 0)
                            // In einem eingepassten Fenster gilt die Änderung nur dort
                            if (v.fitColumns == 0) v.onFontSize = { app.prefs.termFont = it }
                            v.onModsConsumed = { ctrl = false; alt = false }
                            v.onExit = { code -> exited = code }
                            view = v
                            v.post { startShell(v); v.showKeyboard() }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                exited?.let { code ->
                    Text(
                        "[exited, code $code] tap for a new shell",
                        color = Palette.pink, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                            .background(Palette.surfaceHigh, RoundedCornerShape(8.dp))
                            .clickable { exited = null; view?.let(::startShell) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            ExtraKeys(
                ctrl = ctrl, alt = alt,
                onCtrl = { ctrl = !ctrl; view?.stickyCtrl = ctrl },
                onAlt = { alt = !alt; view?.stickyAlt = alt },
                onKey = { view?.sendKey(it) },
                onText = { view?.sendText(it) },
                onZoom = { d -> view?.let { it.chooseFontSize(TermFont.step(it.shownSize + d)) } },
                onWide = { view?.let { it.fitColumns = if (it.fitColumns == 0) TermFont.WIDE else 0 } },
                onPaste = {
                    getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)
                        ?.coerceToText(this@TerminalActivity)?.toString()?.let { view?.paste(it) }
                },
            )
        }
    }

    @Composable
    private fun ExtraKeys(
        ctrl: Boolean, alt: Boolean,
        onCtrl: () -> Unit, onAlt: () -> Unit,
        onKey: (Key) -> Unit, onText: (String) -> Unit, onZoom: (Float) -> Unit, onWide: () -> Unit, onPaste: () -> Unit,
    ) {
        @Composable
        fun K(label: String, active: Boolean = false, action: () -> Unit) {
            Text(
                label,
                color = if (active) Palette.background else Palette.foreground,
                fontFamily = FontFamily.Monospace, fontSize = 15.sp,
                modifier = Modifier.padding(2.dp)
                    .background(if (active) Palette.pink else Palette.surface, RoundedCornerShape(6.dp))
                    .clickable(onClick = action)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            )
        }
        Row(Modifier.fillMaxWidth().background(Palette.background).horizontalScroll(rememberScrollState()).padding(4.dp)) {
            K("esc") { onKey(Key.Esc) }
            K("tab") { onKey(Key.Tab) }
            K("ctrl", ctrl, onCtrl)
            K("alt", alt, onAlt)
            K("←") { onKey(Key.Left) }
            K("↓") { onKey(Key.Down) }
            K("↑") { onKey(Key.Up) }
            K("→") { onKey(Key.Right) }
            K("|") { onText("|") }
            K("~") { onText("~") }
            K("/") { onText("/") }
            K("-") { onText("-") }
            K("ins", action = onPaste)
            K("A−") { onZoom(-1f) }
            K("A+") { onZoom(1f) }
            K("80 cols", action = onWide)
        }
    }

    @Composable
    private fun Setup(state: Bootstrap.State, onStart: () -> Unit, onCancel: () -> Unit) {
        val mono = FontFamily.Monospace
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text("arch linux", color = Palette.lilac, fontFamily = mono, fontSize = 28.sp)
            Spacer(Modifier.height(6.dp))
            Text("Arch Linux ARM in proot, no root needed. About 830 MB to download, 3 GB of free space.",
                color = Palette.dim, fontFamily = mono, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            val log = when (state) {
                is Bootstrap.State.Working -> state.log
                is Bootstrap.State.Failed -> state.log
                else -> emptyList()
            }
            when (state) {
                Bootstrap.State.Idle -> {
                    var choosing by remember { mutableStateOf(false) }
                    if (!choosing) Button("set up") { choosing = true }
                    else SetupChooser(app.packageGroups, app.bootstrap.choice ?: art.faeartz.kittylauncher.linux.SetupChoice(),
                        taken = remember { art.faeartz.kittylauncher.linux.SetupChoice.takenNames(app.proot.rootfs) }, onBack = { choosing = false }) { c ->
                        app.bootstrap.choice = c
                        app.bootstrap.groups = app.packageGroups
                        onStart()
                    }
                }
                is Bootstrap.State.Working -> {
                    Text(state.step, color = Palette.foreground, fontFamily = mono, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    val p = state.progress
                    if (p != null) LinearProgressIndicator(progress = { p }, color = Palette.pink, trackColor = Palette.surfaceHigh, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(color = Palette.pink, trackColor = Palette.surfaceHigh, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Button("cancel", onCancel)
                }
                is Bootstrap.State.Failed -> {
                    Text(state.message, color = Palette.hotPink, fontFamily = mono, fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button("try again", onStart)
                        Button("change selection") { app.bootstrap.changeChoice() }
                    }
                }
                Bootstrap.State.Done -> {}
            }
            Spacer(Modifier.height(16.dp))
            val listState = rememberLazyListState()
            LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.size - 1) }
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(log) { Text(it, color = Palette.dim, fontFamily = mono, fontSize = 11.sp) }
            }
        }
    }

    @Composable
    private fun Button(label: String, onClick: () -> Unit) {
        val shape = RoundedCornerShape(8.dp)
        Text(
            label, color = Palette.pink, fontFamily = FontFamily.Monospace, fontSize = 15.sp,
            modifier = Modifier.border(1.dp, Palette.pink, shape).clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
