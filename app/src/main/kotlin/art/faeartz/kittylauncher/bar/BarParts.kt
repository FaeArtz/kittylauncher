package art.faeartz.kittylauncher.bar

import art.faeartz.kittylauncher.ui.tr
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.apps.LaunchItem
import art.faeartz.kittylauncher.apps.Route
import art.faeartz.kittylauncher.apps.route
import art.faeartz.kittylauncher.ui.AppIcon
import art.faeartz.kittylauncher.ui.LinuxMark
import art.faeartz.kittylauncher.ui.Look
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.frame
import art.faeartz.kittylauncher.voice.Voice

// Die Leiste mit Treffern und Rückfragen: auf der Startseite und über anderen Apps (AssistActivity).

@Composable
internal fun Bar(app: KittyApp, query: String, onQuery: (String) -> Unit, agent: Agent?, onEnter: () -> Unit, onAgent: () -> Unit, onMic: () -> Unit, focusRequester: FocusRequester, onFocus: (Boolean) -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().frame(strong = true, corner = if (app.prefs.look == Look.NIGHT) 24.dp else 10.dp).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("❯ ", color = Palette.pink, fontFamily = Mono, fontSize = 16.sp)
        BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 16.sp),
            cursorBrush = SolidColor(Palette.pink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onEnter() }),
            modifier = Modifier.weight(1f).padding(vertical = 12.dp).focusRequester(focusRequester).onFocusChanged { onFocus(it.isFocused) },
            decorationBox = { inner ->
                if (query.isEmpty()) Text(tr("app or question…"), color = Palette.dim, fontFamily = Mono, fontSize = 16.sp)
                inner()
            },
        )
        MicIcon(Palette.cyan, Modifier.clickable(onClick = onMic).padding(10.dp).size(20.dp))
        Text(agent?.id ?: "agent", color = Palette.violet, fontFamily = Mono, fontSize = 12.sp,
            modifier = Modifier.clickable(onClick = onAgent).padding(horizontal = 10.dp, vertical = 12.dp))
    }
}

/** Ergebnis einer Rechnung in die Zwischenablage; ab Android 13 zeigt das System das selbst an. */
internal fun copyAnswer(context: android.content.Context, text: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText(tr("result"), text))
    if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(context, tr("copied: {}", text), android.widget.Toast.LENGTH_SHORT).show()
}

/** Steht statt der Leiste da, solange das Mikrofon an ist: antippen heißt fertig, × verwirft. */
@Composable
internal fun ListeningBar(voice: Voice, onStop: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val thinking = voice.state == Voice.State.Thinking
    BackHandler { voice.cancel() }
    Row(Modifier.fillMaxWidth().background(Palette.surface, shape).border(1.dp, Palette.pink, shape).clickable(onClick = onStop).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        MicIcon(if (thinking) Palette.dim else Palette.pink, Modifier.size(20.dp))
        // Balken aus Blockzeichen, passend zum Terminal-Look
        val bars = remember { mutableStateListOf<Float>() }
        LaunchedEffect(voice.level) { bars += voice.level; while (bars.size > 8) bars.removeAt(0) }
        if (!thinking) Text(bars.joinToString("") { "▁▂▃▄▅▆▇█"[(it * 7.99f).toInt().coerceIn(0, 7)].toString() }.padStart(8, '▁'),
            color = Palette.lilac, fontFamily = Mono, fontSize = 14.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 10.dp))
        Text(voice.partial.ifEmpty { if (thinking) tr("one moment…") else tr("listening, tap when done") }, color = if (voice.partial.isEmpty()) Palette.dim else Palette.foreground,
            fontFamily = Mono, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 14.dp))
        Text("×", color = Palette.foreground, fontFamily = Mono, fontSize = 20.sp, modifier = Modifier.clickable { voice.cancel() }.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

@Composable
internal fun Results(
    app: KittyApp, hints: Map<LaunchItem, String>, matches: List<LaunchItem>, query: String, icons: Boolean, agent: Agent?,
    open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit, ask: (String) -> Unit, modifier: Modifier, copy: (String) -> Unit,
) {
    val answer = remember(query) { art.faeartz.kittylauncher.apps.Calc.answer(query) }
    val r = route(query, matches, answer)
    // Nah an der Leiste = wichtigster Treffer, darum von unten nach oben
    LazyColumn(modifier, reverseLayout = true) {
        item(key = "agent") {
            Row(Modifier.fillMaxWidth().clickable { ask(query.trim()) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("→ ", color = Palette.cyan, fontFamily = Mono, fontSize = 15.sp)
                Text(tr("ask {}", agent?.label ?: "agent"), color = if (r is Route.Ask) Palette.pink else Palette.cyan, fontFamily = Mono, fontSize = 15.sp)
            }
        }
        if (answer != null) item(key = "answer") {
            Row(Modifier.fillMaxWidth().clickable { copy(answer) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("= $answer", color = if (r is Route.Copy) Palette.pink else Palette.foreground, fontFamily = Mono, fontSize = 22.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(tr("tap to copy"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }
        items(matches.take(30), key = { it.key }) { item ->
            TextRow(app, hints[item], item, r is Route.Open && r.item == item, open, menu, icons)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TextRow(
    app: KittyApp, hint: String?, item: LaunchItem, highlight: Boolean, open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit,
    icons: Boolean = false, mark: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = { open(item) }, onLongClick = { menu(item) }).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icons) { AppIcon(item, app.apps, 32.dp); Spacer(Modifier.width(12.dp)) }
        Text(item.label, color = if (highlight) Palette.pink else Palette.foreground, fontFamily = Mono, fontSize = 17.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        hint?.let { Spacer(Modifier.width(8.dp)); Text(it, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (mark && item is LaunchItem.LinuxApp) { Spacer(Modifier.width(8.dp)); LinuxMark() }
    }
}

@Composable
internal fun MicIcon(color: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier.semantics { contentDescription = tr("speak") }) {
        val u = size.width / 20f
        val line = androidx.compose.ui.graphics.drawscope.Stroke(1.8f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        fun at(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * u, y * u)
        drawRoundRect(color, at(7f, 1.5f), androidx.compose.ui.geometry.Size(6 * u, 10.5f * u), androidx.compose.ui.geometry.CornerRadius(3 * u))
        drawArc(color, 0f, 180f, false, at(4f, 3.5f), androidx.compose.ui.geometry.Size(12 * u, 12 * u), style = line)
        drawLine(color, at(10f, 15.5f), at(10f, 18.5f), 1.8f * u, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, at(7f, 18.5f), at(13f, 18.5f), 1.8f * u, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

@Composable
internal fun MenuEntry(label: String, modifier: Modifier = Modifier.fillMaxWidth(), color: Color = Palette.foreground, onClick: () -> Unit) {
    Text(label, color = color, fontFamily = Mono, fontSize = 15.sp,
        modifier = modifier.clickable(onClick = onClick).padding(vertical = 10.dp))
}

@Composable
internal fun AgentChooser(current: Agent?, installed: (Agent) -> Boolean, onDismiss: () -> Unit, onChoose: (Agent) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp)).padding(16.dp)) {
            Text(tr("which agent?"), color = Palette.lilac, fontFamily = Mono, fontSize = 17.sp)
            Text(tr("runs in the terminal in Arch. if it's missing, kittylauncher asks before installing it."),
                color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
            for (a in Agent.entries) {
                val have = remember(a) { installed(a) }
                Column(Modifier.fillMaxWidth().clickable { onChoose(a) }.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (a == current) "● " else "○ ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
                        Text(a.label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                        if (have) Text(tr("  installed"), color = Palette.violet, fontFamily = Mono, fontSize = 10.sp)
                    }
                    Text(a.about, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 22.dp))
                }
            }
        }
    }
}

@Composable
internal fun InstallAgent(agent: Agent, onDismiss: () -> Unit, onInstall: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp)).padding(16.dp)) {
            Text(tr("install {}?", agent.label), color = Palette.lilac, fontFamily = Mono, fontSize = 17.sp)
            Text(tr("{} is not in your Arch yet. This adds nodejs, npm and {} (from npm) ", agent.label, agent.npmPackage) +
                tr("and updates the system (pacman -Syu). It runs in the terminal, so you see every step."),
                color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 10.dp))
            Row {
                MenuEntry(tr("install"), Modifier.weight(1f), Palette.pink, onInstall)
                MenuEntry(tr("cancel"), Modifier.weight(1f), Palette.dim, onDismiss)
            }
        }
    }
}
