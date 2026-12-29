package art.faeartz.kittylauncher.icons

import art.faeartz.kittylauncher.apps.Group
import art.faeartz.kittylauncher.ui.tr

/**
 * Ein Pixel-Pack aus dem Store oder vom Handy: eine Textdatei, kein Programm. Oben stehen `name: …`, `author: …` und so weiter,
 * dann je Symbol `[name] paketname paketname` und die Zeilen des Bildes. Das Format steht im Store-Repo unter `icons/`.
 */
class PixelPack(val info: Map<String, String>, val style: PixelStyle, private val icons: Map<String, Icon>, private val apps: Map<String, String>) {
    /** [glyph]: einfarbig und 12x12, wird im Stil des Packs gezeichnet. Sonst zählt [picture] so, wie es ist. */
    class Icon(val glyph: BooleanArray?, val picture: PixelPicture) {
        fun draw(style: PixelStyle, group: Group) = glyph?.let { PixelArt.draw(it, style, group) } ?: picture
    }

    val name get() = info.getValue("name")
    val names get() = icons.keys
    val size get() = icons.size

    /** Das Icon einer App: zuerst nach Paketnamen, dann nach dem Symbol, das sie im eingebauten Satz hätte. */
    fun find(pkg: String?, symbol: String?): Icon? = icons[apps[pkg]] ?: icons[symbol]

    companion object {
        const val MAX_BYTES = 256 * 1024
        private const val MAX_ICONS = 500
        val SIZES = 8..32
        private val KEYS = setOf("name", "author", "version", "license", "about", "style")
        private val HEAD = Regex("""\[([a-z0-9][a-z0-9-]{0,39})]((?:\s+[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)*)""")
        private val COLOR = Regex("""color:\s*([A-Za-z0-9#])\s+#?([0-9a-fA-F]{6})""")

        /** Liest ein Pack; wirft mit Zeilennummer, was nicht stimmt, damit man es beim Zeichnen findet. */
        fun parse(text: String): PixelPack {
            require(text.length <= MAX_BYTES) { tr("bigger than {} KB", MAX_BYTES / 1024) }
            val lines = text.removePrefix("\uFEFF").lines().map { it.trim() }
            val info = HashMap<String, String>()
            val colors = hashMapOf('#' to PixelArt.LILAC)
            val icons = LinkedHashMap<String, Icon>()
            val apps = HashMap<String, String>()
            fun bad(i: Int, why: String): Nothing = throw IllegalArgumentException(tr("line {}: {}", i + 1, why))
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                if (line.isEmpty() || line.startsWith("//")) { i++; continue }
                val head = HEAD.matchEntire(line)
                if (head == null) {
                    if (icons.isNotEmpty()) bad(i, tr("expected [name] and then the picture"))
                    val c = COLOR.matchEntire(line)
                    val key = line.substringBefore(':')
                    if (c != null) colors[c.groupValues[1][0]] = 0xff000000.toInt() or c.groupValues[2].toInt(16)
                    else if (key in KEYS && ':' in line) info[key] = line.substringAfter(':').trim().take(200)
                    else bad(i, tr("don't know what to do with \"{}\"", line.take(30)))
                    i++; continue
                }
                val name = head.groupValues[1]
                if (name in icons) bad(i, tr("{} is there twice", name))
                if (icons.size >= MAX_ICONS) bad(i, tr("more than {} icons", MAX_ICONS))
                val rows = lines.drop(i + 1).takeWhile { it.isNotEmpty() && !it.startsWith("[") }
                val n = rows.size
                if (n !in SIZES) bad(i, tr("{} has {} rows, it needs {} to {}", name, n, SIZES.first, SIZES.last))
                rows.forEachIndexed { y, r ->
                    if (r.length != n) bad(i + 1 + y, tr("{} is {} rows high, so this row needs {} characters, not {}", name, n, n, r.length))
                    r.firstOrNull { it != '.' && it !in colors }?.let { bad(i + 1 + y, tr("color {} is not set at the top", it)) }
                }
                val px = IntArray(n * n) { p -> rows[p / n][p % n].let { if (it == '.') 0 else colors.getValue(it) } }
                val plain = n == PixelArt.GRID && rows.all { r -> r.all { it == '.' || it == '#' } }
                icons[name] = Icon(if (plain) BooleanArray(n * n) { px[it] != 0 } else null, PixelPicture(n, px))
                for (pkg in head.groupValues[2].split(' ', '\t').filter { it.isNotEmpty() }) apps.putIfAbsent(pkg, name)
                i += 1 + n
            }
            require(icons.isNotEmpty()) { tr("no icons in it") }
            require(!info["name"].isNullOrBlank()) { tr("the name: line is missing") }
            val style = info["style"]?.let { s -> PixelStyle.of("pixel:$s") ?: throw IllegalArgumentException(tr("style is plain, shaded or cat, not {}", s)) }
            return PixelPack(info, style ?: PixelStyle.PLAIN, icons, apps)
        }
    }
}
