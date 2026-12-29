package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr

/** Was die Katze gerade tut; hängt am Futter ([CatLogic.mood]). */
enum class Pose(val id: String, label: String) {
    SLEEP("sleep", "sleeping"), AWAKE("awake", "awake"), HUNGRY("hungry", "hungry");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
}

/** Fellmuster: welche Bereiche der Vorlage die zweite Farbe bekommen. */
enum class Pattern(val id: String, label: String, val second: String) {
    PLAIN("plain", "plain", ""),
    TABBY("tabby", "tabby", "tz"),
    TUXEDO("tuxedo", "tuxedo", "bwm"),
    PATCHES("patches", "patches", "qz"),
    POINT("point", "point", "awzm");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
}

/**
 * Die Pixelkatzen. Buchstaben sind Bereiche, keine Farben:
 * o Umriss, f Fell, s Schatten, t Streifen, q Fleck, a Ohr, z Schwanz, w Pfote, b Bauch, m Schnauze,
 * e Auge, p Pupille, i Glanz, c Strich (Maul, geschlossenes Auge), n Nase, h Zunge, k Wange, . leer.
 */
object Sprites {
    const val W = 26
    const val H = 22

    private val awake = """
        ..oo............oo........
        ..oao..........oao........
        ..oaao........oaao........
        ..oaafoooooooofaao........
        ..offfffttttffqqqo........
        .offfffffttfffqqqqo.......
        .offfffftfftffqqqqo.......
        .offpipffffffpipqfo.......
        .offpppffffffpppffo.......
        .offepeffnnffepeffo.......
        .okkfffcmccmcfffkko.......
        .osffffmcmmcmffffso.......
        ..osfffmmmmmmfffso...oo...
        ...osssssssssssso...ozzo..
        ....offfbbbbfffo....ozzo..
        ...offffbbbbfqqfo....ozo..
        ...offffbbbbfqqqo....ozo..
        ..offtffbbbbffqqfo..ozzo..
        ..offfsfbbbbfsfffooozzo...
        ..offfsffssffsfffozzzo....
        ..owwwowwoowwowwwoooo.....
        ...oooooooooooooo.........
    """
    private val hungry = """
        ..oo............oo........
        ..oao..........oao........
        ..oaao........oaao........
        ..oaafoooooooofaao........
        ..offfffttttffqqqo........
        .offfffffttfffqqqqo.......
        .offppfftfftffppqqo.......
        .ofpiipffffffpiipfo.......
        .ofpippffffffpippfo.......
        .ofeppeffnnffeppefo.......
        .okkeeffccccffeekko..oo...
        .osffffmchhcmffffso.ozzo..
        ..osfffmmccmmfffso..ozzo..
        ...osssssssssssso...ozzo..
        ....offfbbbbfffo.....ozo..
        ...offffbbbbfqqfo....ozo..
        ...offffbbbbfqqqo....ozo..
        ..offtffbbbbffqqfo..ozzo..
        ..offfsfbbbbfsfffooozzo...
        ..offfsffssffsfffozzzo....
        ..owwwowwoowwowwwoooo.....
        ...oooooooooooooo.........
    """
    private val sleep = """
        ..........................
        ..........................
        ..........................
        ..........................
        ..........................
        ..........................
        ..........................
        .oo............oo.........
        .oao..........oao.........
        .oaao........oaao.........
        .oaafoooooooofaao.........
        .offfffttttffqqqoooooo....
        offfffffttfffqqqqotfttoo..
        offfffftfftffqqqqofttffqo.
        offffffffffffqqqfoffffqqqo
        offcfcffffffcfcffoffffqqqo
        offfcfffnnfffcfffoffffqqqo
        okkfffcmccmcfffkkoffffffso
        osffffmcmmcmffffoooooooooo
        .osfffmmmmmmffoozzzzzzzzzo
        ..ossssssssssozzzzzzzzzzoo
        ...oooooooooooooooooooooo.
    """
    private val frames: Map<Pose, List<String>> = mapOf(Pose.AWAKE to awake, Pose.HUNGRY to hungry, Pose.SLEEP to sleep)
        .mapValues { (_, raw) -> raw.trimIndent().lines().filter { it.isNotBlank() } }

    /**
     * Im zweiten Bild rückt alles ab Spalte [from] bis Zeile [last] um [dx] nach rechts und [up] nach oben. Bis ganz
     * oben, damit auch ein höher gemalter Schwanz am Stück wedelt.
     */
    private class Motion(val from: Int, val last: Int, val dx: Int, val up: Int)

    /** Der Schwanz wedelt, beim Schlafen hebt sich der Rücken. */
    private val motions = mapOf(
        Pose.AWAKE to Motion(19, 14, 1, 0), Pose.HUNGRY to Motion(20, 13, 1, 0), Pose.SLEEP to Motion(17, 12, 0, 1),
    )

    /** Bewegt das fertige Bild samt Gemaltem, damit ein übermalter Schwanz mitwedelt. */
    private fun move(px: IntArray, pose: Pose): IntArray {
        val m = motions.getValue(pose)
        val out = px.copyOf()
        for (y in 0..m.last) for (x in m.from until W) {
            out[y * W + x] = if (x - m.dx < m.from) 0 else px[(y + m.up) * W + x - m.dx]
        }
        return out
    }

    fun rows(pose: Pose): List<String> = frames.getValue(pose)

    /** Pixel als ARGB, zeilenweise; Selbstgemaltes liegt über der Vorlage. */
    fun render(look: CatLook, pose: Pose, frame: Int = 0, blink: Boolean = false): IntArray {
        val out = IntArray(W * H)
        val line = outline(look.fur)
        val rows = rows(pose)
        val shut = blink && look.blinks
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                out[y * W + x] = when (ch) {
                    '.' -> 0
                    'o', 'c' -> line
                    'e', 'p', 'i' -> when {
                        // Zu: nur der untere Rand des Auges bleibt als Strich
                        shut -> if (rows[y + 1][x] in "epi") look.fur else line
                        ch == 'e' -> look.eyes
                        ch == 'i' -> SHINE
                        else -> PUPIL
                    }
                    'n', 'h' -> PINK
                    'k' -> mix(look.fur, PINK, 0.35)
                    's' -> mix(look.fur, NIGHT, 0.22)
                    'a' -> if ('a' in look.pattern.second) look.second else mix(look.fur, PINK, 0.45)
                    else -> if (ch in look.pattern.second) look.second else look.fur
                }
            }
        }
        // Beim Blinzeln liegt das Lid auch über gemalten Augen (abschaltbar, z. B. für eine Sonnenbrille)
        look.paint[pose]?.forEach { (i, c) -> if (i in out.indices && !(shut && rows[i / W][i % W] in "epi")) out[i] = c }
        return if (frame.mod(2) == 0) out else move(out, pose)
    }

    /** Dunkles Fell braucht auf der schwarzen Kachel einen hellen Umriss, helles einen dunklen. */
    fun outline(fur: Int): Int {
        val r = fur shr 16 and 0xff
        val g = fur shr 8 and 0xff
        val b = fur and 0xff
        return if (r * 0.299 + g * 0.587 + b * 0.114 < 75) mix(fur, 0xFFB48CFF.toInt(), 0.6) else mix(fur, NIGHT, 0.75)
    }

    private fun mix(a: Int, b: Int, t: Double): Int {
        fun ch(s: Int) = ((a shr s and 0xff) * (1 - t) + (b shr s and 0xff) * t).toInt()
        return (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private const val PUPIL = 0xFF120C1C.toInt()
    private const val SHINE = 0xFFFFFFFF.toInt()
    private const val PINK = 0xFFFF7AD9.toInt()
    private const val NIGHT = 0xFF140E1E.toInt()
}
