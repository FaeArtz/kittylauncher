package art.faeartz.kittylauncher.terminal

import art.faeartz.kittylauncher.ui.tr
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
                    else -> Setup(s, onStart = ::startSetup, onCancel = app.bootstrap::cancel)
                }
            }
        }
    }

    override fun onDestroy() {
        // Beim Drehen/Aufklappen bleibt die Activity (configChanges), echtes Schließen beendet die Shell.
        if (isFinishing) { session?.close(); session = null }
        super.onDestroy()
    }

    /** Die Shell ist zu Ende. Dann bleibt beim Weggehen keine Karte liegen, hinter der nichts mehr läuft. */
    private var ended = false

    override fun onStop() {
        super.onStop()
        if (ended && !isChangingConfigurations) finishAndRemoveTask()
    }

    private val askNotifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    override fun onResume() {
        super.onResume()
        // Für "Linux läuft" und neue Fenster aus dem Hintergrund; ohne läuft alles, nur still
        // Nur einmal: nach einem Nein kommt onResume sofort wieder, das fragte gleich ein zweites Mal
        val once = getSharedPreferences("asked", MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !once.getBoolean("notifications", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            once.edit().putBoolean("notifications", true).apply()
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startSetup() {
        app.scope.launch { app.bootstrap.install() }
        // Lädt und entpackt eine Weile: ohne den Service räumt Android die App dabei im Hintergrund weg
        art.faeartz.kittylauncher.wayland.LinuxService.start(this)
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
    private fun Terminal() = TerminalPane(app, intent.getIntExtra(EXTRA_COLUMNS, 0), Modifier.fillMaxSize(), start = ::startShell, onEnded = { ended = it })

    @Composable
    private fun Setup(state: Bootstrap.State, onStart: () -> Unit, onCancel: () -> Unit) {
        val mono = FontFamily.Monospace
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text("arch linux", color = Palette.lilac, fontFamily = mono, fontSize = 28.sp)
            Spacer(Modifier.height(6.dp))
            Text(tr("Arch Linux ARM in proot, no root needed. About 830 MB to download, 3 GB of free space."),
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
                    if (!choosing) Button(tr("set up")) { choosing = true }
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
                    Button(tr("cancel"), onCancel)
                }
                is Bootstrap.State.Failed -> {
                    Text(state.message, color = Palette.hotPink, fontFamily = mono, fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(tr("try again"), onStart)
                        Button(tr("change selection")) { app.bootstrap.changeChoice() }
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
