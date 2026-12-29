package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Die Form des Launchers: Rahmen, Hintergrund und Startseite. Die Farben kommen weiter aus dem [Theme]. */
enum class Look(val id: String, label: String, about: String) {
    CLASSIC("classic", "classic", "a big clock and calm, plain tiles"),
    TERMINAL("terminal", "terminal", "tiles like terminal windows, the title sits in the frame"),
    NIGHT("night", "night sky", "stars, hills and frosted tiles"),
    PIXEL("pixel", "pixel", "a pixel city at night and chunky frames");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val aboutEnglish = about
    val about: String get() = tr(aboutEnglish)

    /** Zeigt das Pixeltier neben der Uhr. */
    val hasPet get() = this == TERMINAL || this == PIXEL

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: CLASSIC
    }
}

/** Gewähltes Aussehen als Compose-Zustand, gesetzt von [art.faeartz.kittylauncher.apps.Prefs]. */
object Style {
    var look by mutableStateOf(Look.CLASSIC)
    var monoIcons by mutableStateOf(false)
    /** Welche Icons gerade gelten (Pack samt Stand); "" = die eigenen der Apps. Gesetzt von AppRepository. */
    var iconSet by mutableStateOf("")
    var pet by mutableStateOf(Pet.CAT)
    var corners by mutableStateOf(Corners.LOOK)
    /** Deckkraft der Kacheln in Prozent; null = wie der [Look] es vorsieht. */
    var opacity by mutableStateOf<Int?>(null)

    const val GAP = 4
    /** Rand um jede Kachel. */
    var gap by mutableStateOf(GAP.dp)
    /** Rahmendicke in dp; null = wie der [Look] es vorsieht. */
    var border by mutableStateOf<Int?>(null)
    /** Milchglas auch in den Looks, die es nicht von sich aus haben. */
    var glass by mutableStateOf(false)

    /** Milchglas ist nur zu sehen, wenn die Kachel nicht fast deckend ist. */
    fun alpha(own: Float) = opacity?.let { it / 100f } ?: if (glass) minOf(own, 0.62f) else own
}

/** Wie rund die Ecken von Kacheln und Leisten sind. Der Pixel-Look hat seine eigenen Rahmen. */
enum class Corners(val id: String, label: String, val scale: Float) {
    SHARP("sharp", "sharp", 0f), LOOK("look", "normal", 1f), ROUND("round", "round", 1.8f);
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)

    /** Begrenzt, sonst schneidet die Rundung Schrift am Kachelrand an. */
    fun of(own: Dp): Dp = if (this == ROUND) (own * scale).coerceAtMost(maxOf(own, 24.dp)) else own * scale

    companion object { fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: LOOK }
}

/** Kante der Pixelrahmen. */
private val PX = 3.dp

/** Rahmen einer Kachel oder Leiste im gewählten [Look]; schneidet den Inhalt passend zu. */
fun Modifier.frame(strong: Boolean = false, corner: Dp? = null): Modifier = composed {
    when (Style.look) {
        Look.CLASSIC -> RoundedCornerShape(Style.corners.of(corner ?: 8.dp)).let {
            clip(it).glass().background(Palette.surface.copy(alpha = Style.alpha(0.85f))).edge(1.dp, if (strong) Palette.selection else Palette.surfaceHigh, it)
        }
        Look.TERMINAL -> RoundedCornerShape(Style.corners.of(corner ?: 9.dp)).let {
            clip(it).glass().background(lerp(Palette.background, Palette.surface, 0.45f).copy(alpha = Style.alpha(0.94f))).edge(1.5.dp, if (strong) Palette.violet else Palette.selection, it)
        }
        Look.NIGHT -> RoundedCornerShape(Style.corners.of(corner ?: 20.dp)).let {
            clip(it).frosted().background(Palette.surface.copy(alpha = Style.alpha(0.62f))).edge(1.dp, Color.White.copy(alpha = 0.1f), it)
        }
        Look.PIXEL -> drawBehind {
            pixelFrame(
                Palette.background.copy(alpha = Style.alpha(0.92f)),
                if (strong) Palette.pink else Palette.violet,
                if (strong) lerp(Palette.pink, Palette.background, 0.5f) else Palette.selection,
            )
        }.padding(PX)
    }
}

/** Rahmenlinie; 0 heißt keine, denn border(0.dp) malt trotzdem eine haarfeine. */
private fun Modifier.edge(own: Dp, color: Color, shape: RoundedCornerShape): Modifier =
    (Style.border?.dp ?: own).let { if (it == 0.dp) this else border(it, color, shape) }

private fun Modifier.glass() = if (Style.glass) frosted() else this

/** Milchglas: zeigt hinter der Kachel das schon vorher weichgezeichnete Hintergrundbild, statt in jedem Bild zu filtern. */
private fun Modifier.frosted(): Modifier = composed {
    var at by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { at = it.positionInRoot() }.drawBehind { Backdrop.drawSoft(this, at) }
}

/** Rahmen aus dicken Pixeln mit fehlenden Ecken: oben und links hell, unten und rechts dunkel. */
private fun DrawScope.pixelFrame(fill: Color, light: Color, dark: Color) {
    val p = PX.toPx()
    val (w, h) = size
    drawRect(fill, Offset(p, p), Size(w - 2 * p, h - 2 * p))
    drawRect(dark, Offset(p, h - p), Size(w - 2 * p, p))
    drawRect(dark, Offset(w - p, p), Size(p, h - 2 * p))
    drawRect(light, Offset(p, 0f), Size(w - 2 * p, p))
    drawRect(light, Offset(0f, p), Size(p, h - 2 * p))
}

/** Eine Kachel; im Terminal-Look steht [title] (und rechts [info]) in der oberen Rahmenlinie. */
@Composable
fun Tile(title: String?, modifier: Modifier = Modifier, info: String? = null, strong: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    if (Style.look != Look.TERMINAL || title == null) {
        Box(modifier.frame(strong), content = content)
        return
    }
    Box(modifier) {
        Box(Modifier.fillMaxSize().padding(top = TITLE / 2).frame(strong).padding(top = TITLE / 2), content = content)
        Row(Modifier.fillMaxWidth().height(TITLE).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TitleText(title, Palette.lilac, Modifier.weight(1f, fill = false))
            info?.let { TitleText(it, Palette.pink, Modifier.padding(start = 12.dp)) }
        }
    }
}

private val TITLE: Dp = 14.dp

@Composable
private fun TitleText(s: String, color: Color, modifier: Modifier) {
    Text(s.lowercase(), color = color, fontFamily = Mono, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.background(Palette.background, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp))
}
