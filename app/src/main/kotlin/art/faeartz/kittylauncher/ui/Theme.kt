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
}

object Themes {
    const val WALLPAPER = "wallpaper"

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
    )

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
        return derive(WALLPAPER, "from wallpaper", h, h2, h3, if (s < 0.12f) 0.1f else (0.45f + s).coerceAtMost(1f))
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
