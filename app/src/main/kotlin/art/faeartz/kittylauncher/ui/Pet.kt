package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Das Pixeltier auf der Startseite. `#` Fell, `o` zweite Farbe, `x` dunkleres Fell, `+` hell, `e` Auge
 * (beim Blinzeln wie Fell), `.` leer.
 */
enum class Pet(val id: String, val label: String, sprite: String, second: String? = null) {
    CAT("cat", "cat", """
        ..#......#......
        .###....###.....
        .##########.....
        .##########...#.
        .#e####e###....#
        .##########....#
        .o##oo##o##....#
        ..#############.
        ...###########..
        ...###########..
        ...##x##.##x##..
        ...##....##.....
    """),
    FOX("fox", "fox", """
        .x.....x........
        .xo...ox........
        .#######........
        #########.....++
        ##e###e##....+++
        #########...####
        +++###+++..####.
        .+++x+++######..
        ..+++++#######..
        ....#########...
        ....##x##.x##...
        ....xx....xx....
    """),
    BUNNY("bunny", "bunny", """
        ..##...##.......
        ..#o...o#.......
        ..#o...o#.......
        ..##...##.......
        ..#######.......
        .#########......
        .##e###e##......
        .o###o###o###...
        ..###########+..
        ...#########++..
        ...##########...
        ..+++###.+++....
    """),
    /** Flügel oben und unten im Wechsel. */
    BAT("bat", "bat", """
        x....#.....#....x
        xx...##...##...xx
        xxxx.#######.xxxx
        xxxxx#e###e#xxxxx
        .xxxx#######xxxx.
        ..xx.##+#+##.xx..
        ......#####......
        .......#.#.......
    """, """
        .....#.....#.....
        .....##...##.....
        .....#######.....
        ..xxx#e###e#xxx..
        .xxxx#######xxxx.
        xxxx.##+#+##.xxxx
        xx....#####....xx
        .......#.#.......
    """),
    FROG("frog", "frog", """
        ................
        ...##......##...
        ..#++#....#++#..
        ..#e+######e+#..
        ..############..
        .##############.
        .#o##########o#.
        .##xxxxxxxxxx##.
        ..############..
        .###+++++++####.
        ####.######.####
        .xxx........xxx.
    """),
    GHOST("ghost", "ghost", """
        .....######.....
        ...##########...
        ..############..
        ..############..
        .###ee####ee###.
        .###ee####ee###.
        .##oo######oo##.
        .######xx######.
        .##############.
        .##############.
        .###.####.####..
        ..#...##...##...
    """);

    /** Ein Bild, oder zwei zum Flattern. */
    val frames: List<List<String>> = listOfNotNull(sprite, second).map { f -> f.trim().lines().map { it.trim() } }

    companion object {
        /** Platz für ein Tier in Pixeln; kleinere stehen mittig darin. */
        const val WIDTH = 17
        const val HEIGHT = 12
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: CAT
    }
}

/** Das Tier in [width] Breite. Blinzelt ab und zu, solange [awake] (Seite zu sehen); sonst kostet es nichts. */
@Composable
fun PetView(pet: Pet, width: Dp, modifier: Modifier = Modifier, awake: Boolean = false, outline: Boolean = false) {
    var blink by remember { mutableStateOf(false) }
    LaunchedEffect(awake) {
        blink = false
        while (awake) { delay((2500..6000).random().toLong()); blink = true; delay(160); blink = false }
    }
    var frame by remember(pet) { mutableIntStateOf(0) }
    LaunchedEffect(awake, pet) { while (awake && pet.frames.size > 1) { delay(420); frame = (frame + 1) % pet.frames.size } }
    Canvas(modifier.size(width, width * Pet.HEIGHT / Pet.WIDTH)) {
        // Ganze Pixel, sonst bleiben zwischen den Kästchen Haarlinien
        val p = (size.width / Pet.WIDTH).toInt().coerceAtLeast(1).toFloat()
        val rows = pet.frames[frame]
        // Mit dem Flügelschlag nach unten geht es ein Pixel nach oben
        val top = ((size.height / p - rows.size) / 2).toInt().coerceAtLeast(0) - if (frame == 1) 1 else 0
        val left = ((size.width / p - rows[0].length) / 2).toInt().coerceAtLeast(0)
        // Dunkle Kontur: vor der Pixel-Stadt kann das Fell genau die Farbe des Himmels haben
        if (outline) rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, c -> if (c != '.' && c != ' ') drawRect(Palette.background, Offset((left + x - 0.5f) * p, (top + y - 0.5f) * p), Size(p * 2, p * 2)) }
        }
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, c ->
                val color = when (c) {
                    '#' -> Palette.lilac
                    'x' -> Palette.violet
                    'o' -> Palette.pink
                    '+' -> Palette.foreground
                    'e' -> if (blink) Palette.violet else Palette.background
                    else -> null
                }
                if (color != null) drawRect(color, Offset((left + x) * p, (top + y) * p), Size(p, p))
            }
        }
    }
}
