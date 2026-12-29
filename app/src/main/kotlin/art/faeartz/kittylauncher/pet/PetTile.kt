package art.faeartz.kittylauncher.pet

import art.faeartz.kittylauncher.ui.tr
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.owl.Placement
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Tile
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** So viele Bildpunkte ist die kürzere Seite der Welt hoch oder breit. */
private const val WORLD = 64
/** So oft wird nach Uhr, Akku und Musik gesehen. */
private const val LOOK_MS = 4_000L
/** Erst danach gilt eine Bewegung als Streicheln: schnelles Wischen blättert weiter die Seite. */
private const val REST_MS = 110L

/** Die Kachel. Tippen und langsames Streicheln gehören dem Tier, langes Drücken dem Verschieben ([onHold]). */
@Composable
fun PetTile(app: KittyApp, p: Placement, visible: Boolean, onHold: () -> Unit) {
    val host = remember(p.instance) { app.pets.host(p.instance) }
    val haptic = LocalHapticFeedback.current
    val hold by rememberUpdatedState(onHold)
    val theme = Palette.theme
    LaunchedEffect(host, theme) { host.theme(theme) }
    var zoom by remember { mutableIntStateOf(1) }
    /** Weckt die Schleife nach einer Berührung: sie schläft sonst bis zu einer halben Sekunde. */
    val wake = remember { kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED) }

    LaunchedEffect(visible, host) {
        if (!visible) return@LaunchedEffect
        host.look(back = true)
        var last = System.nanoTime()
        var looked = last
        try {
            while (true) {
                val now = System.nanoTime()
                if (now - looked > LOOK_MS * 1_000_000) { host.look(back = false); looked = now }
                val r = host.step((now - last) / 1e9f)
                last = now
                if (r and 4 != 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                kotlinx.coroutines.withTimeoutOrNull(art.faeartz.kittylauncher.owl.untilTick(art.faeartz.kittylauncher.owl.Calm.pause((r ushr 8).toLong()))) { wake.receive() }
            }
        } finally {
            host.command("bye")
        }
    }

    val m = remember(host, host.changes) { host.memory }
    // Ohne Hintergrund fällt auch der Rahmen weg, dann läuft es direkt über das Hintergrundbild
    PetFrame(m.optBoolean("bare"), m.optString("name").ifBlank { "pet" }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            LaunchedEffect(host, w, h) {
                zoom = (minOf(w, h) / WORLD).coerceAtLeast(1)
                // Aufrunden: am Rand lieber ein halber Bildpunkt zu viel als ein Streifen
                host.size((w + zoom - 1) / zoom, (h + zoom - 1) / zoom)
            }
            Canvas(Modifier.fillMaxSize()
                .semantics { contentDescription = host.describe(); onClick("pet") { host.command("feed:"); wake.trySend(Unit); true } }
                .pointerInput(host) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun at(x: Float) = x / zoom
                        val on = host.touch(0, at(down.position.x), at(down.position.y))
                        var stroking = false
                        var moved = false
                        try {
                            while (true) {
                                val e = if (moved || stroking) awaitPointerEvent() else {
                                    val left = viewConfiguration.longPressTimeoutMillis - (System.nanoTime() / 1_000_000 - down.uptimeMillis)
                                    try { withTimeout(left.coerceAtLeast(1)) { awaitPointerEvent() } } catch (_: PointerEventTimeoutCancellationException) { hold(); return@awaitEachGesture }
                                }
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (c.isConsumed) break
                                val far = (c.position - down.position).getDistance() > viewConfiguration.touchSlop
                                if (!stroking && far) {
                                    if (!on || c.uptimeMillis - down.uptimeMillis < REST_MS) { moved = true; break }
                                    stroking = true
                                }
                                if (!c.pressed) {
                                    c.consume()
                                    if (!stroking) { host.touch(1, at(c.position.x), at(c.position.y)); wake.trySend(Unit) }
                                    break
                                }
                                if (stroking) { c.consume(); host.touch(2, at(c.position.x), at(c.position.y)); wake.trySend(Unit) }
                            }
                        } finally {
                            if (stroking) host.touch(3, 0f, 0f)
                        }
                    }
                }) {
                host.frames // liest den Zähler: ein neues Bild zeichnet nur diese Fläche neu
                host.bitmap?.let { drawImage(it.asImageBitmap(), dstOffset = IntOffset.Zero, dstSize = IntSize(it.width * zoom, it.height * zoom), filterQuality = FilterQuality.None) }
            }
        }
    }
}

@Composable
private fun PetFrame(bare: Boolean, title: String, content: @Composable () -> Unit) {
    if (bare) Box(Modifier.fillMaxSize()) { content() } else Tile(title, Modifier.fillMaxSize()) { content() }
}

private fun picture(w: Int, h: Int, fill: (IntArray) -> Unit): ImageBitmap {
    val a = IntArray(w * h).also(fill)
    return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private fun JSONArray?.texts(): List<String> = this?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

@Composable
private fun Pixels(image: ImageBitmap, modifier: Modifier, tint: Color? = null) = Canvas(modifier) {
    val k = minOf(size.width / image.width, size.height / image.height)
    val s = IntSize((image.width * k).toInt(), (image.height * k).toInt())
    drawImage(image, dstOffset = IntOffset(((size.width - s.width) / 2).toInt(), ((size.height - s.height) / 2).toInt()), dstSize = s, filterQuality = FilterQuality.None,
        colorFilter = tint?.let { androidx.compose.ui.graphics.ColorFilter.tint(it) })
}

/** Tier aussuchen, benennen und nachsehen, was es mag und gefunden hat. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PetDialog(app: KittyApp, instance: String, onDismiss: () -> Unit) {
    val host = remember { app.pets.host(instance) }
    val catalog = remember { JSONObject(if (Native.loaded) Native.petCatalog() else "{}") }
    val m = remember(host.changes) { host.memory }
    val tinted = m.optBoolean("tinted")
    val theme = Palette.theme
    val tint = remember(tinted, theme) { if (tinted) intArrayOf(theme.accent, art.faeartz.kittylauncher.pet.lighter(theme.accent), theme.second) else IntArray(0) }
    var name by remember { mutableStateOf(m.optString("name")) }
    val species = remember { catalog.optJSONArray("species")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty() }
    val levels = catalog.optJSONArray("levels")
    val level = levels?.let { l -> (0 until l.length()).count { m.optDouble("bond") >= l.getDouble(it) } } ?: 1

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.fillMaxWidth().border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(12.dp)) {
                if (name.isEmpty()) Text(tr("give it a name"), color = Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                BasicTextField(name, { name = it.take(16).replace("\n", ""); host.command("name:$name") }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp), cursorBrush = SolidColor(Palette.pink), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            }
            species.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { s ->
                        val id = s.getString("id")
                        val on = id == m.optString("species")
                        val image = remember(id, tint) { picture(64, 48) { Native.petPortrait(id, tint, it) } }
                        Column(Modifier.weight(1f).border(1.dp, if (on) Palette.pink else Palette.surfaceHigh, RoundedCornerShape(6.dp))
                            .clickable { if (!on) host.command("species:$id") }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Pixels(image, Modifier.fillMaxWidth().aspectRatio(64f / 48f))
                            Text(tr(id), color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 9.sp, maxLines = 1)
                        }
                    }
                }
            }
            Check(tr("in the colors of your theme"), tinted) { host.command("tinted:${if (it) 1 else 0}") }
            Check(tr("no background, just the pet"), m.optBoolean("bare")) { host.command("bare:${if (it) 1 else 0}") }
            val days = ((System.currentTimeMillis() - m.optLong("born")) / 86_400_000).coerceAtLeast(0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("♥\uFE0E".repeat(level), color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
                Text("♡\uFE0E".repeat(5 - level), color = Palette.dim, fontFamily = Mono, fontSize = 15.sp)
                Text(if (days == 0L) tr("  new here") else if (days == 1L) tr("  with you for 1 day") else tr("  with you for {} days", days), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            }
            val likes = species.firstOrNull { it.getString("id") == m.optString("species") }?.optJSONArray("likes").texts()
            val tasted = m.optJSONArray("tasted").texts()
            Text(tr("food · tap to give it"), color = Palette.lilac, fontFamily = Mono, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (id in catalog.optJSONArray("food").texts()) {
                    val love = id in tasted && id in likes
                    Icon(id, if (love) Palette.pink else Palette.surfaceHigh, dark = false) { host.command("feed:$id"); onDismiss() }
                }
            }
            val finds = m.optJSONArray("finds").texts()
            val placed = m.optJSONArray("placed").texts()
            val all = catalog.optJSONArray("finds").texts()
            Text(tr("things it found · {} of {}", finds.size, all.size), color = Palette.lilac, fontFamily = Mono, fontSize = 12.sp)
            Text(if (finds.isEmpty()) tr("once it trusts you, it brings something back when you were away for a while.") else tr("tap to put up to three on display."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (id in all) Icon(id, if (id in placed) Palette.pink else Palette.surfaceHigh, dark = id !in finds) { if (id in finds) host.command("place:$id") }
            }
            OutlineButton(tr("done"), onClick = onDismiss)
        }
    }
}

@Composable
private fun Check(text: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { change(!on) }.padding(vertical = 4.dp)) {
    Text(if (on) "[x] " else "[ ] ", color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 13.sp)
    Text(text, color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp)
}

@Composable
private fun Icon(id: String, edge: Color, dark: Boolean, tap: () -> Unit) {
    val image = remember(id) { picture(9, 8) { Native.petIcon(id, it) } }
    Box(Modifier.size(38.dp).border(1.dp, edge, RoundedCornerShape(6.dp)).clickable(onClick = tap).semantics { contentDescription = if (dark) tr("not found yet") else tr(when (id) { "shell" -> "seashell"; "key" -> "old key"; else -> id }) }.padding(6.dp)) {
        Pixels(image, Modifier.fillMaxSize(), tint = if (dark) Palette.selection else null)
    }
}

/** Wie der Kern die helle Farbe zum Akzent mischt. */
internal fun lighter(rgb: Int): Int = listOf(16, 8, 0).fold(0) { a, s -> a or (((rgb shr s and 255) + (255 - (rgb shr s and 255)) * 0.72f).toInt() shl s) }
