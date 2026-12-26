package art.faeartz.kittylauncher.linux

/** Eine Linux-App aus einer .desktop-Datei (freedesktop Desktop Entry Spec, das Nötige davon). */
data class DesktopEntry(
    /** Dateiname ohne .desktop, z. B. "org.codeberg.dnkl.foot". */
    val id: String,
    val name: String,
    val exec: String,
    val icon: String?,
    val categories: List<String>,
    val terminal: Boolean,
    val keywords: List<String> = emptyList(),
) {
    /** Befehlszeile ohne Feldcodes (%f, %U, …), als Argumentliste. */
    fun argv(): List<String> = DesktopEntryParser.execArgs(exec)

    companion object {
        fun parse(id: String, text: String, lang: String = "en"): DesktopEntry? = DesktopEntryParser.parse(id, text, lang)
    }
}

object DesktopEntryParser {
    fun parse(id: String, text: String, lang: String): DesktopEntry? {
        val keys = mutableMapOf<String, String>()
        var inMain = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("[")) {
                inMain = line == "[Desktop Entry]"
                continue
            }
            if (!inMain) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            keys.putIfAbsent(line.substring(0, eq).trim(), unescape(line.substring(eq + 1).trim()))
        }
        if (keys["Type"] != "Application") return null
        if (keys["NoDisplay"] == "true" || keys["Hidden"] == "true") return null
        val exec = keys["Exec"]?.takeIf { it.isNotBlank() } ?: return null
        // Name[de_DE] vor Name[de] vor Name
        val name = keys["Name[${lang}_${lang.uppercase()}]"] ?: keys["Name[$lang]"] ?: keys["Name"] ?: return null
        fun list(k: String) = (keys["$k[$lang]"] ?: keys[k])?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        return DesktopEntry(
            id = id,
            name = name,
            exec = exec,
            icon = keys["Icon"]?.takeIf { it.isNotBlank() },
            categories = list("Categories"),
            terminal = keys["Terminal"] == "true",
            keywords = list("Keywords"),
        )
    }

    private fun unescape(v: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < v.length) {
            val c = v[i]
            if (c == '\\' && i + 1 < v.length) {
                when (v[i + 1]) {
                    's' -> sb.append(' '); 'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                    '\\' -> sb.append('\\'); ';' -> sb.append("\\;")
                    else -> sb.append(c).append(v[i + 1])
                }
                i += 2
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    /**
     * Zerlegt Exec in Argumente: Anführungszeichen wie in der Spec, Feldcodes (%f %F %u %U %i %c %k …)
     * fallen weg, %% wird %. Wir starten Apps immer ohne Dateien.
     */
    fun execArgs(exec: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        var has = false
        var i = 0
        while (i < exec.length) {
            val c = exec[i]
            when {
                quoted && c == '\\' && i + 1 < exec.length -> { cur.append(exec[i + 1]); i++ }
                c == '"' -> { quoted = !quoted; has = true }
                !quoted && c.isWhitespace() -> {
                    if (has || cur.isNotEmpty()) out += cur.toString()
                    cur.setLength(0); has = false
                }
                c == '%' && i + 1 < exec.length -> {
                    if (exec[i + 1] == '%') cur.append('%')
                    i++
                    has = true
                }
                else -> { cur.append(c); has = true }
            }
            i++
        }
        if (has || cur.isNotEmpty()) out += cur.toString()
        // Ein Argument, das nur aus einem Feldcode bestand, ist jetzt leer: weg damit
        return out.filter { it.isNotEmpty() }
    }
}
