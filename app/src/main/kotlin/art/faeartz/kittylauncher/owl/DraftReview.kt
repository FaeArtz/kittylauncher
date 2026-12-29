package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.frame
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Vorschau und Rechte eines vorgelegten Widgets. Die Vorschau läuft ohne jedes Recht und reagiert nicht auf Tippen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DraftReview(app: KittyApp, draft: Draft, page: Int, rows: Int, onLater: () -> Unit, onAdded: (Placement?) -> Unit) {
    val widgets = app.widgets
    var rights by remember(draft) { mutableStateOf<JSONObject?>(null) }
    var added by remember(draft) { mutableStateOf<JSONObject?>(null) }
    val before = remember(draft) { widgets.catalog.source(draft.id) }
    val tiles = remember(draft) { widgets.placements.value.count { it.widget == draft.id } }
    val host = remember(draft) { widgets.preview(draft) }
    DisposableEffect(host) { onDispose { widgets.endPreview(host) } }
    LaunchedEffect(draft) {
        val r = widgets.rights(draft.source)
        added = before?.let { RightKinds.added(widgets.rights(it), r) }
        rights = r
    }
    BackHandler(onBack = onLater)
    Box(Modifier.fillMaxSize().background(Palette.background).pointerInput(Unit) { detectTapGestures {} }) {
        Column(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(Catalog.title(draft.source, draft.name), color = Palette.lilac, fontFamily = Mono, fontSize = 20.sp)
            Text(if (before == null) tr("your agent built this widget. it only runs once you add it.") else if (tiles == 1) tr("your agent changed this widget. your tile keeps the old one until you say yes.") else tr("your agent changed this widget. your {} tiles keep the old one until you say yes.", tiles),
                color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
            val r = rights
            if (r != null) {
                val size = r.optJSONArray("size")
                val w = (size?.optDouble(0, 2.0)?.toInt() ?: 2).coerceIn(1, GRID_COLS)
                val h = (size?.optDouble(1, 2.0)?.toInt() ?: 2).coerceIn(1, rows)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val cell = minOf(maxWidth, 480.dp) / GRID_COLS
                        Box(Modifier.size(cell * w, cell * h).pointerInput(Unit) {
                            // Vor dem Widget weggefangen: die Vorschau soll nichts auslösen
                            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                        }) { WidgetTile(app, host, Placement(host.instance, host.widget, 0, 0, 0, w, h), cell, cell * h, visible = true) {} }
                    }
                    if (RightKinds.used(r).isNotEmpty()) Text(tr("the preview has no permissions yet, so its data is missing."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    r.optString("description").takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp) }
                    added?.takeIf { it.length() > 0 }?.let {
                        Text(tr("new in this version:"), color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
                        Rights(it)
                        Text(tr("all of it:"), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
                    }
                    Rights(r)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(if (tiles > 0) tr("update") else tr("add")) {
                        val id = widgets.catalog.import(draft.name, draft.source)
                        widgets.reload(id)
                        widgets.drafts.drop()
                        onAdded(if (tiles > 0) null else widgets.add(id, w, h, page, GRID_COLS, rows))
                    }
                    OutlineButton(tr("later"), onClick = onLater)
                    OutlineButton(tr("throw away"), Palette.dim) { widgets.drafts.drop(); onAdded(null) }
                }
            }
        }
    }
}

/** Beschreiben, was man haben möchte; der Agent baut es im Terminal. */
@Composable
internal fun DescribeWidget(app: KittyApp, modifier: Modifier, onAsk: (String) -> Unit) {
    var wish by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val stop = when {
        !app.proot.installed -> tr("this needs linux, set it up first: type \"terminal\" in the bar.")
        app.prefs.agentBackend != "arch" -> tr("this needs an agent in arch. yours run in termux: settings → termux.")
        else -> null
    }
    LaunchedEffect(Unit) { if (stop == null) runCatching { focus.requestFocus() } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("say what the widget should show and what happens when you tap it."), color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp)
        BasicTextField(wish, { wish = it.take(2000) }, Modifier.fillMaxWidth().heightIn(min = 120.dp).frame(strong = true, corner = 10.dp).padding(14.dp).focusRequester(focus),
            textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp), cursorBrush = SolidColor(Palette.pink),
            decorationBox = { inner -> if (wish.isEmpty()) Text(tr("a pixel moon that shows tonight's phase…"), color = Palette.dim, fontFamily = Mono, fontSize = 15.sp); inner() })
        Text(tr("{} writes it in the terminal. when it is done, press home: you see a preview and what it may do, and decide.", app.prefs.agent?.label ?: tr("your agent")),
            color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)
        (problem ?: stop)?.let { Text(it, color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp) }
        if (stop == null && wish.isNotBlank()) OutlineButton(tr("build it")) {
            scope.launch {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.widgets.drafts.prompt(wish) } }
                    .onSuccess(onAsk).onFailure { problem = tr("that did not work: {}", it.message) }
            }
        }
    }
}
