package art.faeartz.kittylauncher.terminal

import art.faeartz.kittylauncher.ui.tr
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Palette

/**
 * Terminal mit Tastenleiste, für das eigene Fenster und die aufgeklappte Kachel. [start] hängt eine Shell an die
 * fertig vermessene Ansicht. Ohne [onExit] bietet sie nach dem Ende eine neue Shell an.
 */
@Composable
fun TerminalPane(app: KittyApp, columns: Int, modifier: Modifier, start: (TerminalView) -> Unit, onEnded: (Boolean) -> Unit = {}, onExit: (() -> Unit)? = null) {
    val context = LocalContext.current
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var exited by remember { mutableStateOf<Int?>(null) }
    var view by remember { mutableStateOf<TerminalView?>(null) }

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx ->
                    TerminalView(ctx, app.prefs.termFont).also { v ->
                        v.setPadding(12, 8, 12, 8)
                        v.fitColumns = columns
                        // In einem eingepassten Fenster gilt die Änderung nur dort
                        if (columns == 0) v.onFontSize = { app.prefs.termFont = it }
                        v.onModsConsumed = { ctrl = false; alt = false }
                        v.onExit = { code -> if (onExit != null) onExit() else { exited = code; onEnded(true) } }
                        view = v
                        v.post { start(v); v.showKeyboard() }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            exited?.let { code ->
                Text(
                    tr("[exited, code {}] tap for a new shell", code),
                    color = Palette.pink, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                        .background(Palette.surfaceHigh, RoundedCornerShape(8.dp))
                        .clickable { exited = null; onEnded(false); view?.let(start) }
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
            onWide = { view?.toggleWide() },
            onKeyboard = { view?.toggleKeyboard() },
            onPaste = {
                context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)
                    ?.coerceToText(context)?.toString()?.let { view?.paste(it) }
            },
        )
    }
}

@Composable
private fun ExtraKeys(
    ctrl: Boolean, alt: Boolean,
    onCtrl: () -> Unit, onAlt: () -> Unit,
    onKey: (Key) -> Unit, onText: (String) -> Unit, onZoom: (Float) -> Unit, onWide: () -> Unit, onKeyboard: () -> Unit, onPaste: () -> Unit,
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
    var functions by remember { mutableStateOf(false) }
    if (functions) Row(Modifier.fillMaxWidth().background(Palette.background).horizontalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, top = 4.dp)) {
        for (i in Key.FUNCTION) Key.entries[i].let { k -> K(k.name) { onKey(k) } }
    }
    Row(Modifier.fillMaxWidth().background(Palette.background).horizontalScroll(rememberScrollState()).padding(4.dp)) {
        K("⌨", action = onKeyboard)
        K("esc") { onKey(Key.Esc) }
        K("tab") { onKey(Key.Tab) }
        K("ctrl", ctrl, onCtrl)
        K("alt", alt, onAlt)
        K("←") { onKey(Key.Left) }
        K("↓") { onKey(Key.Down) }
        K("↑") { onKey(Key.Up) }
        K("→") { onKey(Key.Right) }
        K("fn", functions) { functions = !functions }
        K("|") { onText("|") }
        K("~") { onText("~") }
        K("/") { onText("/") }
        K("-") { onText("-") }
        K(tr("paste"), action = onPaste)
        K("A−") { onZoom(-1f) }
        K("A+") { onZoom(1f) }
        K(tr("80 cols"), action = onWide)
    }
}
