package art.faeartz.kittylauncher.owl

import org.json.JSONObject

/**
 * Die Theme-Namen der Widgets in finn-term-Farben: color0–15 wie die Terminal-Palette
 * (native/crates/kitty-core/src/term.rs), die anderen Namen aus ui/Palette.kt. finn-term hat kein
 * Grün; `green` ist Violett wie im Terminal.
 */
object OwlTheme {
    private val ansi = longArrayOf(
        0x060409, 0xff5ca8, 0x8a63d2, 0xd7a7ff, 0x6b4fa3, 0xff7ad9, 0x7fd6e8, 0xcbbde0,
        0x4d3a6e, 0xff7ad9, 0xb48cff, 0xe6c8ff, 0x9d7fe0, 0xffa3e6, 0xa8e6f2, 0xf5eefc,
    )

    val colors: Map<String, Long> = buildMap {
        ansi.forEachIndexed { i, c -> put("color$i", c) }
        put("black", ansi[0]); put("red", ansi[1]); put("green", ansi[2]); put("yellow", ansi[3])
        put("blue", ansi[4]); put("magenta", ansi[5]); put("cyan", ansi[6]); put("white", ansi[7])
        put("bright_red", ansi[9]); put("bright_green", ansi[10]); put("bright_yellow", ansi[11])
        put("bright_blue", ansi[12]); put("bright_magenta", ansi[13]); put("bright_cyan", ansi[14])
        put("accent", 0xb48cff); put("purple", 0xb48cff); put("orange", 0xffa3e6); put("brown", 0x6d5a8e)
        put("foreground", 0xcbbde0); put("background", 0x060409); put("muted", 0x6d5a8e)
        put("surface", 0x140e1e); put("border", 0x3a2a55); put("selection", 0x3a2a55); put("cursor", 0xff7ad9)
        put("bright_foreground", 0xf5eefc); put("dark_foreground", 0x6d5a8e)
        put("lighter_background", 0x231733); put("dark_background", 0x000000)
    }.mapValues { it.value or 0xff000000 }

    fun json(): JSONObject = JSONObject().apply { colors.forEach { (k, v) -> put(k, v) } }

    fun argb(name: String): Int = (colors[name] ?: 0xff888888).toInt()
}
