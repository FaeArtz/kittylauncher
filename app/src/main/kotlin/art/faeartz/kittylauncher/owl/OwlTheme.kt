package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Theme
import org.json.JSONObject

/**
 * Die Theme-Namen der Widgets in den Farben des gewählten Themes: color0–15 wie im Terminal, die anderen
 * Namen aus den Rollen in ui/Theme.kt. finn-term hat kein Grün; `green` ist dort Violett wie im Terminal.
 */
object OwlTheme {
    private var cached: Pair<Theme, Map<String, Long>>? = null

    val colors: Map<String, Long> get() {
        val t = Palette.theme
        cached?.let { (of, map) -> if (of === t) return map }
        return build(t).also { cached = t to it }
    }

    private fun build(t: Theme): Map<String, Long> = buildMap<String, Int> {
        val ansi = t.ansi
        ansi.forEachIndexed { i, c -> put("color$i", c) }
        put("black", ansi[0]); put("red", ansi[1]); put("green", ansi[2]); put("yellow", ansi[3])
        put("blue", ansi[4]); put("magenta", ansi[5]); put("cyan", ansi[6]); put("white", ansi[7])
        put("bright_red", ansi[9]); put("bright_green", ansi[10]); put("bright_yellow", ansi[11])
        put("bright_blue", ansi[12]); put("bright_magenta", ansi[13]); put("bright_cyan", ansi[14])
        put("accent", t.accent); put("purple", t.accent); put("orange", ansi[13]); put("brown", t.dim)
        put("foreground", t.foreground); put("background", t.background); put("muted", t.dim)
        put("surface", t.surface); put("border", t.selection); put("selection", t.selection); put("cursor", t.second)
        put("bright_foreground", ansi[15]); put("dark_foreground", t.dim)
        put("lighter_background", t.surfaceHigh); put("dark_background", 0x000000)
    }.mapValues { it.value.toLong() or 0xff000000 }

    fun json(): JSONObject = JSONObject().apply { colors.forEach { (k, v) -> put(k, v) } }

    fun argb(name: String): Int = (colors[name] ?: 0xff888888).toInt()
}
