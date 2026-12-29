package art.faeartz.kittylauncher.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Ein Farbschema für Launcher, Terminal und Widgets. Alle Farben 0xRRGGBB, [ansi] ist color0–15 des Terminals. */
class Theme(
    val id: String, val label: String,
    val background: Int, val surface: Int, val surfaceHigh: Int, val selection: Int,
    val foreground: Int, val dim: Int,
    val accent: Int, val accentDeep: Int, val second: Int, val alert: Int, val third: Int,
    val ansi: IntArray,
) {
    /** Für den Rust-Kern: color0–15, Vordergrund, Hintergrund, Cursor. */
    fun terminal(): IntArray = ansi + intArrayOf(foreground, background, second)

    /** Dasselbe Theme auf ganz schwarzem Grund: auf OLED bleiben diese Pixel aus. */
    fun deepBlack() = Theme(id, label, 0, surface, surfaceHigh, selection, foreground, dim, accent, accentDeep, second, alert, third,
        ansi.copyOf().also { if (it[0] == background) it[0] = 0 })
}

/** Rezept für das eigene Theme: drei Farbtöne (0–359) und wie kräftig die Farben sind (0–100). */
data class Recipe(val first: Int, val second: Int, val third: Int, val strength: Int) {
    fun theme() = Themes.derive(Themes.OWN, tr("your own"), first.toFloat(), second.toFloat(), third.toFloat(), strength / 100f)
    override fun toString() = "$first,$second,$third,$strength"

    companion object {
        /** null, wenn der Text kein Rezept ist (alte oder fremde Sicherung). */
        fun parse(s: String?): Recipe? {
            val n = s?.split(',')?.map { it.trim().toIntOrNull() ?: return null } ?: return null
            if (n.size != 4 || n.take(3).any { it !in 0..359 } || n[3] !in 0..100) return null
            return Recipe(n[0], n[1], n[2], n[3])
        }

        /** Startpunkt für die Regler: ungefähr das Theme, das gerade gilt. */
        fun like(t: Theme): Recipe {
            fun hue(c: Int) = Themes.hueAndSaturation(c).first.toInt() % 360
            val strength = (Themes.hueAndSaturation(t.accent).second * 100).toInt().coerceIn(0, 100)
            return Recipe(hue(t.accent), hue(t.second), hue(t.third), strength)
        }
    }
}

object Themes {
    const val WALLPAPER = "wallpaper"
    const val OWN = "own"

    /** finn-term, 1:1 aus dem kitty-Theme in linux-rice/finn-term-theme. */
    val finnTerm = Theme(
        "finn-term", "finn-term",
        background = 0x060409, surface = 0x140e1e, surfaceHigh = 0x231733, selection = 0x3a2a55,
        foreground = 0xcbbde0, dim = 0x6d5a8e,
        accent = 0xb48cff, accentDeep = 0x8a63d2, second = 0xff7ad9, alert = 0xff5ca8, third = 0x7fd6e8,
        ansi = intArrayOf(
            0x060409, 0xff5ca8, 0x8a63d2, 0xd7a7ff, 0x6b4fa3, 0xff7ad9, 0x7fd6e8, 0xcbbde0,
            0x4d3a6e, 0xff7ad9, 0xb48cff, 0xe6c8ff, 0x9d7fe0, 0xffa3e6, 0xa8e6f2, 0xf5eefc,
        ),
    )

    val ready: List<Theme> = listOf(
        finnTerm,
        derive("moonlight", "moonlight", 226f, 262f, 190f),
        derive("frost", "frost", 192f, 222f, 165f, 0.8f),
        derive("orchid", "orchid", 312f, 274f, 205f),
        derive("cherry", "cherry", 342f, 312f, 25f),
        derive("sunset", "sunset", 18f, 326f, 275f),
        derive("moss", "moss", 142f, 88f, 178f, 0.7f),
        derive("ash", "ash", 262f, 262f, 262f, 0.08f),
        known("dracula", "dracula", 0x282a36, 0x343746, 0x3a3d4e, 0x44475a, 0xf8f8f2, 0x6272a4,
            accent = 0xbd93f9, accentDeep = 0x9a76d6, second = 0xff79c6, alert = 0xff5555, third = 0x8be9fd,
            0x21222c, 0xff5555, 0x50fa7b, 0xf1fa8c, 0xbd93f9, 0xff79c6, 0x8be9fd, 0xf8f8f2,
            0x6272a4, 0xff6e6e, 0x69ff94, 0xffffa5, 0xd6acff, 0xff92df, 0xa4ffff, 0xffffff),
        known("catppuccin", "catppuccin mocha", 0x1e1e2e, 0x27273a, 0x313244, 0x45475a, 0xcdd6f4, 0x6c7086,
            accent = 0xcba6f7, accentDeep = 0x9d80c9, second = 0xf5c2e7, alert = 0xf38ba8, third = 0x89dceb,
            0x45475a, 0xf38ba8, 0xa6e3a1, 0xf9e2af, 0x89b4fa, 0xf5c2e7, 0x94e2d5, 0xbac2de,
            0x585b70, 0xf38ba8, 0xa6e3a1, 0xf9e2af, 0x89b4fa, 0xf5c2e7, 0x94e2d5, 0xa6adc8),
        known("rose-pine", "rosé pine", 0x191724, 0x1f1d2e, 0x26233a, 0x403d52, 0xe0def4, 0x6e6a86,
            accent = 0xc4a7e7, accentDeep = 0x9079b5, second = 0xebbcba, alert = 0xeb6f92, third = 0x9ccfd8,
            0x26233a, 0xeb6f92, 0x31748f, 0xf6c177, 0x9ccfd8, 0xc4a7e7, 0xebbcba, 0xe0def4,
            0x6e6a86, 0xeb6f92, 0x31748f, 0xf6c177, 0x9ccfd8, 0xc4a7e7, 0xebbcba, 0xe0def4),
        known("tokyo-night", "tokyo night", 0x1a1b26, 0x1f2335, 0x292e42, 0x3b4261, 0xc0caf5, 0x565f89,
            accent = 0x7aa2f7, accentDeep = 0x5f7fc9, second = 0xbb9af7, alert = 0xf7768e, third = 0x7dcfff,
            0x15161e, 0xf7768e, 0x9ece6a, 0xe0af68, 0x7aa2f7, 0xbb9af7, 0x7dcfff, 0xa9b1d6,
            0x414868, 0xf7768e, 0x9ece6a, 0xe0af68, 0x7aa2f7, 0xbb9af7, 0x7dcfff, 0xc0caf5),
        known("nord", "nord", 0x2e3440, 0x343b49, 0x3b4252, 0x4c566a, 0xd8dee9, 0x4c566a,
            accent = 0x88c0d0, accentDeep = 0x5e81ac, second = 0xb48ead, alert = 0xbf616a, third = 0x8fbcbb,
            0x3b4252, 0xbf616a, 0xa3be8c, 0xebcb8b, 0x81a1c1, 0xb48ead, 0x88c0d0, 0xe5e9f0,
            0x4c566a, 0xbf616a, 0xa3be8c, 0xebcb8b, 0x81a1c1, 0xb48ead, 0x8fbcbb, 0xeceff4),
    )

    /**
     * Bekannte Farbschemata mit den Farben ihrer Projekte. Im Terminal unverändert; was im Launcher Schrift ist,
     * wird bei Bedarf heller, denn als Editorfarbe dürfen manche davon blasser sein als hier.
     */
    private fun known(
        id: String, label: String, background: Int, surface: Int, surfaceHigh: Int, selection: Int, foreground: Int, dim: Int,
        accent: Int, accentDeep: Int, second: Int, alert: Int, third: Int, vararg ansi: Int,
    ) = Theme(id, label, background, surface, surfaceHigh, selection, foreground, lift(dim, background, 3.1f),
        lift(accent, background, 6.1f), lift(accentDeep, background, 4f), lift(second, background, 6.1f), lift(alert, background, 5.1f), lift(third, background, 6.1f), ansi)

    /** [c] im selben Farbton so weit aufgehellt, dass der Kontrast auf [on] reicht. */
    fun lift(c: Int, on: Int, want: Float): Int {
        if (contrast(c, on) >= want) return c
        val (h, s) = hueAndSaturation(c)
        return readable(h, s, want * (luminance(on) + 0.05f) - 0.05f)
    }

    fun byId(id: String?): Theme? = ready.firstOrNull { it.id == id }

    /**
     * Baut ein dunkles Theme aus drei Farbtönen (0–360). Helligkeiten sind fest, damit Text immer lesbar
     * bleibt, egal welcher Farbton kommt. Rot, Grün und Gelb im Terminal bleiben rot, grün und gelb.
     */
    fun derive(id: String, label: String, first: Float, second: Float, third: Float, saturation: Float = 1f): Theme {
        fun c(h: Float, s: Float, l: Float) = readable(h, (s * saturation).coerceIn(0f, 1f), l)
        // Bedeutungsfarben behalten auch in blassen Themes Farbe, sonst sähen Fehler wie Text aus
        fun sign(h: Float, l: Float) = readable(h, 0.45f + 0.4f * saturation, l)
        val bg = hsl(first, 0.38f * saturation, 0.025f)
        val fg = c(first, 0.35f, 0.62f)
        return Theme(
            id, label,
            background = bg, surface = hsl(first, 0.36f * saturation, 0.085f),
            surfaceHigh = hsl(first, 0.38f * saturation, 0.145f), selection = hsl(first, 0.36f * saturation, 0.25f),
            foreground = fg, dim = c(first, 0.24f, 0.17f),
            accent = c(first, 0.95f, 0.38f), accentDeep = c(first, 0.6f, 0.22f),
            second = c(second, 0.95f, 0.42f), alert = sign(350f, 0.33f), third = c(third, 0.7f, 0.55f),
            ansi = intArrayOf(
                bg, sign(350f, 0.33f), sign(145f, 0.4f), sign(45f, 0.5f), c(first, 0.6f, 0.22f), c(second, 0.95f, 0.42f), c(third, 0.7f, 0.55f), fg,
                c(first, 0.24f, 0.12f), sign(350f, 0.45f), sign(145f, 0.58f), sign(45f, 0.66f), c(first, 0.95f, 0.38f), c(second, 0.95f, 0.58f), c(third, 0.7f, 0.68f), c(first, 0.4f, 0.88f),
            ),
        )
    }

    /** Theme aus den Hauptfarben des Hintergrundbilds; fehlen welche oder ähneln sie sich, werden Töne daneben genommen. */
    fun fromWallpaper(primary: Int, secondary: Int?, tertiary: Int?): Theme {
        val (h, s) = hueAndSaturation(primary)
        val others = listOfNotNull(secondary, tertiary).map(::hueAndSaturation).filter { it.second > 0.15f }.map { it.first }
        val h2 = others.firstOrNull { hueDistance(it, h) > 25f } ?: ((h + 45f) % 360f)
        val h3 = others.firstOrNull { hueDistance(it, h) > 25f && hueDistance(it, h2) > 25f } ?: ((h + 320f) % 360f)
        // graue Bilder geben ein graues Theme, alles andere volle Farben
        return derive(WALLPAPER, tr("from wallpaper"), h, h2, h3, if (s < 0.12f) 0.1f else (0.45f + s).coerceAtMost(1f))
    }

    fun hueDistance(a: Float, b: Float): Float = abs(a - b).let { min(it, 360f - it) }

    fun hueAndSaturation(rgb: Int): Pair<Float, Float> {
        val r = (rgb shr 16 and 0xff) / 255f; val g = (rgb shr 8 and 0xff) / 255f; val b = (rgb and 0xff) / 255f
        val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val d = hi - lo
        if (d < 0.02f) return 0f to 0f
        val h = when (hi) { r -> ((g - b) / d + 6f) % 6f; g -> (b - r) / d + 2f; else -> (r - g) / d + 4f } * 60f
        val l = (hi + lo) / 2f
        return h to d / (1f - abs(2f * l - 1f)).coerceAtLeast(0.01f)
    }

    fun hsl(h: Float, s: Float, l: Float): Int {
        val a = s * min(l, 1f - l)
        fun f(n: Float): Int { val k = (n + h / 30f) % 12f; return ((l - a * max(-1f, min(min(k - 3f, 9f - k), 1f))) * 255f + 0.5f).toInt().coerceIn(0, 255) }
        return f(0f) shl 16 or (f(8f) shl 8) or f(4f)
    }

    /** Farbton mit einer bestimmten Leuchtdichte: Blau und Gelb sind bei gleichem HSL-Wert sehr verschieden hell. */
    private fun readable(h: Float, s: Float, luminance: Float): Int {
        var lo = 0f; var hi = 1f
        repeat(18) { val m = (lo + hi) / 2f; if (luminance(hsl(h, s, m)) < luminance) lo = m else hi = m }
        return hsl(h, s, hi)
    }

    fun luminance(rgb: Int): Float {
        fun f(v: Int): Double { val c = v / 255.0; return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4) }
        return (0.2126 * f(rgb shr 16 and 0xff) + 0.7152 * f(rgb shr 8 and 0xff) + 0.0722 * f(rgb and 0xff)).toFloat()
    }

    fun contrast(a: Int, b: Int): Float { val x = luminance(a); val y = luminance(b); return (max(x, y) + 0.05f) / (min(x, y) + 0.05f) }
}
