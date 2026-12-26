package art.faeartz.kittylauncher.cats

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.delay
import java.time.ZoneId

/** Eine Pixelkatze, in ganzen Bildpunkten vergrößert, damit sie scharf bleibt. [phase] versetzt das Blinzeln. */
@Composable
fun PixelCat(look: CatLook, pose: Pose, modifier: Modifier, animate: Boolean = true, phase: Int = 0) {
    var beat by remember { mutableIntStateOf(phase) }
    LaunchedEffect(animate, pose) {
        while (animate) {
            delay(if (pose == Pose.SLEEP) 1100 else if (pose == Pose.HUNGRY) 350 else 700)
            beat++
        }
    }
    val frame = beat % 2
    val blink = pose != Pose.SLEEP && beat % 7 == 3
    val image = remember(look, pose, frame, blink) {
        Bitmap.createBitmap(Sprites.render(look, pose, frame, blink), Sprites.W, Sprites.H, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Canvas(modifier) {
        val k = minOf(size.width / Sprites.W, size.height / Sprites.H).toInt().coerceAtLeast(1)
        val w = Sprites.W * k
        val h = Sprites.H * k
        val left = ((size.width - w) / 2).toInt()
        val top = (size.height - h).toInt()
        drawImage(image, dstOffset = IntOffset(left, top), dstSize = IntSize(w, h), filterQuality = FilterQuality.None)
        if (pose == Pose.SLEEP) Z.forEach { (x, y) ->
            val up = if (frame == 0) 0 else 1
            drawRect(Color(0xFF8A63D2), androidx.compose.ui.geometry.Offset((left + (x + 19) * k).toFloat(), (top + (y + 3 - up) * k).toFloat()),
                androidx.compose.ui.geometry.Size(k.toFloat(), k.toFloat()))
        }
    }
}

/** Ein kleines z über der schlafenden Katze. */
private val Z = listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 2 to 1, 1 to 2, 0 to 3, 1 to 3, 2 to 3, 3 to 3)

/** Uhrzeit, die weiterläuft, solange [active]. */
@Composable
fun rememberNow(active: Boolean = true, key: Any? = null): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active, key) {
        while (active) {
            now = System.currentTimeMillis()
            delay(10_000)
        }
    }
    return now
}

/**
 * Die Kachel: Katze antippen = gefüttert, lange drücken = ihre Ansicht. Oben Klo und "alle"; nach jedem
 * Eintrag steht dort kurz "rückgängig". Lange drücken neben den Katzen öffnet das Kachel-Menü.
 */
@Composable
fun CatsTile(app: KittyApp, visible: Boolean, onMenu: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val cats = app.cats
    val s by cats.state.collectAsState()
    val now = rememberNow(visible, s)
    val zone = ZoneId.systemDefault()
    var undo by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    LaunchedEffect(undo) { if (undo != null) { delay(8_000); undo = null } }
    val menu by rememberUpdatedState(onMenu)

    fun log(kind: Care, ids: List<String?>, who: String) {
        // Doppelt getippt ist nicht doppelt gefüttert
        val fresh = ids.filter { id -> s.last(kind, id)?.let { System.currentTimeMillis() - it.at > 60_000 } ?: true }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        undo = if (fresh.isEmpty()) "gerade erst eingetragen" to emptyList() else "$who ${kind.done}".trim() to cats.log(kind, fresh)
    }

    Column(
        Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Palette.surface.copy(alpha = 0.85f))
            .border(1.dp, Palette.surfaceHigh, RoundedCornerShape(8.dp))
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { menu() }, onTap = { context.startActivity(CatsActivity.intent(context, null)) })
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            val u = undo
            if (u != null) {
                Text(u.first, color = Palette.foreground, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (u.second.isNotEmpty()) Chip("rückgängig", Palette.pink) { cats.remove(u.second); undo = null }
            } else {
                Text("katzen", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                if (s.litter.mode != Mode.OFF) {
                    val last = s.last(Care.LITTER, null)
                    val due = CatLogic.litterDue(s, now, zone)
                    Chip("klo " + (last?.let { CatLogic.span(now - it.at) } ?: "?"), if (due != null && now >= due) Palette.pink else Palette.dim) {
                        log(Care.LITTER, listOf(null), "")
                    }
                }
                if (s.cats.size > 1) Chip("alle", Palette.lilac) { log(Care.FOOD, s.cats.map { it.id }, "alle") }
            }
        }
        if (s.cats.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("antippen: katzen anlegen", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp)
            }
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val each = maxOf(64.dp, maxWidth / s.cats.size)
            Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                s.cats.forEachIndexed { i, c ->
                    key(c.id) {
                        val pose = CatLogic.mood(s, c, now, zone)
                        val medsDue = CatLogic.medsDue(s, c, now, zone)?.let { now >= it } == true
                        val line = CatLogic.foodLine(s, c, now, zone)
                        val feed by rememberUpdatedState { log(Care.FOOD, listOf(c.id), c.name) }
                        Column(
                            Modifier.width(each).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                                .semantics { contentDescription = "${c.name}, ${pose.label}, $line. Antippen: gefüttert" }
                                .pointerInput(c.id) {
                                    detectTapGestures(onTap = { feed() }, onLongPress = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        context.startActivity(CatsActivity.intent(context, c.id))
                                    })
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PixelCat(c.look, pose, Modifier.fillMaxWidth().weight(1f), animate = visible, phase = i * 2)
                            Text(if (medsDue) "${c.name} +med" else c.name, color = if (medsDue) Palette.cyan else Palette.foreground,
                                fontFamily = Mono, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(line, color = if (pose == Pose.HUNGRY) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, color: Color, onTap: () -> Unit) {
    val tap by rememberUpdatedState(onTap)
    Text(label, color = color, fontFamily = Mono, fontSize = 11.sp, maxLines = 1,
        modifier = Modifier.pointerInput(Unit) { detectTapGestures { tap() } }.padding(horizontal = 8.dp, vertical = 6.dp))
}
