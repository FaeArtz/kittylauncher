package art.faeartz.kittylauncher.terminal

import art.faeartz.kittylauncher.ui.tr
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.linux.Bootstrap
import art.faeartz.kittylauncher.owl.Placement
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Tile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Die Shells hinter den Terminal-Kacheln. Sie gehören der App, nicht der Seite: Blättern, Drehen und ein neu
 * aufgebauter Launcher lassen sie weiterlaufen. Von selbst startet keine, erst beim Antippen.
 */
class TileTerminals(private val app: KittyApp) {
    private val sessions = mutableStateMapOf<String, TerminalSession>()
    /** Kachel, deren Terminal gerade groß offen ist und die Tastatur hat. */
    var open by mutableStateOf<String?>(null)
    /** Zählt geänderte Befehle, damit die Kacheln sie neu lesen. */
    var changes by mutableIntStateOf(0); private set

    fun session(instance: String): TerminalSession? = sessions[instance]

    /** Läuft statt einer leeren Shell zuerst; danach bleibt die Shell offen. */
    fun command(instance: String): String = app.widgets.store.restore(instance).optString("command")

    fun setCommand(instance: String, command: String) {
        app.widgets.store.save(instance, JSONObject().put("command", command.trim()), null)
        end(instance)
        changes++
    }

    fun columns(instance: String): Int = TermFont.columnsFor(command(instance).split(' '))

    /** Zeigt die Shell der Kachel in [view], startet sie beim ersten Mal in dessen Größe. */
    fun attach(instance: String, view: TerminalView) {
        view.session = sessions[instance] ?: run {
            art.faeartz.kittylauncher.wayland.LinuxService.start(app)
            app.proot.prepare()
            TerminalSession.start(app.proot.shellArgv(command(instance).ifBlank { null }), app.proot.hostEnv(), app.proot.filesDir.path, view.rows(), view.cols())
                ?.also { sessions[instance] = it }
        }
    }

    fun end(instance: String) {
        if (open == instance) open = null
        sessions.remove(instance)?.close()
    }

    companion object { const val WIDGET = "native:terminal" }
}

/** Die Kachel: zeigt, was in der Shell steht. Tippen klappt sie auf, langes Drücken gehört dem Verschieben. */
@Composable
fun TerminalTile(app: KittyApp, p: Placement, visible: Boolean, onHold: () -> Unit) {
    val context = LocalContext.current
    val terminals = app.terminals
    val state by app.bootstrap.state.collectAsState()
    val ready = state is Bootstrap.State.Done
    val command = remember(p.instance, terminals.changes) { terminals.command(p.instance) }
    val session = terminals.session(p.instance)
    val hold by rememberUpdatedState(onHold)
    val tap by rememberUpdatedState { if (ready) terminals.open = p.instance else context.startActivity(TerminalActivity.intent(context)) }
    Tile(command.ifBlank { "terminal" }, Modifier.fillMaxSize()) {
        // Groß offen hat die große Ansicht die Shell: zwei Ansichten stritten sich um ihre Größe
        if (session != null && terminals.open != p.instance) key(session) {
            AndroidView(
                factory = { c ->
                    TerminalView(c, app.prefs.termFont * TILE_FONT).apply {
                        setPadding(12, 8, 12, 8)
                        isFocusable = false
                        fitColumns = terminals.columns(p.instance)
                        pauseMs = TILE_PAUSE_MS
                        onExit = { terminals.end(p.instance) }
                        this.session = session
                    }
                },
                modifier = Modifier.fillMaxSize().padding(4.dp),
                update = { it.watching = visible },
            )
        } else if (session == null) {
            Column(Modifier.align(Alignment.Center).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("❯ " + if (!ready) "linux" else command.ifBlank { "shell" }, color = Palette.pink, fontFamily = Mono, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (ready) tr("tap to start") else tr("not set up yet, tap to start"), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
            }
        }
        Box(Modifier.fillMaxSize().semantics { contentDescription = tr("terminal tile") }
            .pointerInput(p.instance) { detectTapGestures(onLongPress = { hold() }) { tap() } })
    }
}

/** Aufgeklappt über dem ganzen Startbildschirm, mit Tastatur. Zurück, × und die Home-Taste klappen zu, die Shell läuft weiter. */
@Composable
fun OpenTileTerminal(app: KittyApp, instance: String) {
    val terminals = app.terminals
    val host = LocalView.current
    val scope = rememberCoroutineScope()
    BackHandler { terminals.open = null }
    DisposableEffect(instance) {
        onDispose { host.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(host.windowToken, 0) }
    }
    Column(Modifier.fillMaxSize().background(Palette.background).pointerInput(Unit) { detectTapGestures {} }
        .systemBarsPadding().displayCutoutPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(terminals.command(instance).ifBlank { "terminal" }, color = Palette.lilac, fontFamily = Mono, fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("×", color = Palette.pink, fontFamily = Mono, fontSize = 22.sp,
                modifier = Modifier.semantics { contentDescription = tr("close") }.clickable { terminals.open = null }.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        key(instance) {
            TerminalPane(app, terminals.columns(instance), Modifier.weight(1f).fillMaxWidth(),
                start = { terminals.attach(instance, it) }, onExit = {
                    // Kurz stehen lassen: sonst trifft das Loslassen von Enter nach "exit" den Startbildschirm darunter
                    scope.launch { delay(300); terminals.end(instance) }
                })
        }
    }
}

/** Was die Kachel beim Start ausführt. */
@Composable
fun CommandDialog(app: KittyApp, instance: String, onDismiss: () -> Unit) {
    val old = remember(instance) { app.terminals.command(instance) }
    // Alles markiert: wer tippt, ersetzt den alten Befehl
    var field by remember { mutableStateOf(TextFieldValue(old, TextRange(0, old.length))) }
    val text = field.text
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(tr("command"), color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
            Text(tr("runs when you start the tile, for example btop. leave it empty for a plain shell."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            Box(Modifier.fillMaxWidth().border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(12.dp)) {
                if (text.isEmpty()) Text("shell", color = Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                LaunchedEffect(Unit) { focus.requestFocus() }
                BasicTextField(field, { field = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp),
                    cursorBrush = SolidColor(Palette.pink), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            }
            if (app.terminals.session(instance) != null && text.trim() != old) Text(tr("saving closes the shell that runs in this tile."), color = Palette.hotPink, fontFamily = Mono, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("save")) { if (text.trim() != old) app.terminals.setCommand(instance, text); onDismiss() }
                OutlineButton(tr("back"), Palette.dim, onDismiss)
            }
        }
    }
}

/** In der Kachel etwas kleiner als im großen Terminal, damit mehr hineinpasst. */
private const val TILE_FONT = 0.75f
/** So oft sieht die Kachel nach Neuem; öfter lohnt sich nur beim Tippen. */
private const val TILE_PAUSE_MS = 200L
