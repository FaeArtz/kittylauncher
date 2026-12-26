package art.faeartz.kittylauncher.purr

/**
 * `purr` im Linux: Handy-Funktionen für Skripte und Agents. Hier der Teil ohne Android, damit er
 * testbar ist; die Brücke ist [PurrBridge], die Befehle [PurrCommands], das Skript assets/guest/purr.
 *
 * Ablauf: das Skript legt <id>.req in $XDG_RUNTIME_DIR/purr (Befehl und Argumente, je mit NUL
 * beendet), die App legt sofort <id>.ack an und schreibt dann <id>.done: erste Zeile der Status, danach
 * die Antwort (meist JSON). Dateien gehen über <id>.in/ (Linux → Handy) und <id>.out/ (Handy → Linux).
 */
enum class Area(val id: String, val label: String, val commands: List<String>, val about: String) {
    BASIS("basis", "basis", listOf("battery", "notify", "share", "open", "clipboard"),
        "akku, benachrichtigungen, teilen, öffnen, zwischenablage"),
    FILES("dateien", "handy-dateien", listOf("folders", "ls", "get", "put", "pick"),
        "freigegebene ordner lesen und schreiben, dateiauswahl"),
    LOCATION("standort", "standort", listOf("location"), "ungefährer standort"),
    SENSORS("sensoren", "sensoren", listOf("steps", "environment"), "schritte, luftdruck, licht, temperatur"),
    CALENDAR("kalender", "kalender", listOf("calendar"), "termine der nächsten tage"),
    CONTACTS("kontakte", "kontakte", listOf("contacts"), "kontakte suchen");

    companion object {
        fun byId(id: String) = entries.firstOrNull { it.id == id }
        fun of(command: String) = entries.firstOrNull { command in it.commands }
    }
}

/** Antwort an das Skript; [code] ist sein Exit-Code, [note] ein Hinweis, den es auf stderr zeigt. */
sealed class Reply(val status: String, val code: Int, val body: String, val note: String = "") {
    class Ok(body: String = "", note: String = "") : Reply("ok", 0, body, note)
    /** Nichts zu sagen: kein Standort, keine Datei, kein Sensor. */
    class None(why: String) : Reply("none", 1, why)
    class Usage(text: String) : Reply("usage", 2, text)
    /** Bereich aus oder Android-Erlaubnis fehlt: der Mensch muss etwas einschalten. */
    class Denied(why: String) : Reply("denied", 3, why)
    /** Erlaubt, aber gerade nicht möglich (kittylauncher nicht vorne): später nochmal. */
    class NotNow(why: String) : Reply("later", 6, why)
    class Error(why: String) : Reply("error", 5, why)

    fun encode(): String = status + (if (note.isEmpty()) "" else " " + note.replace('\n', ' ')) + "\n$body"
}

object Purr {
    const val INBOX = "purr"
    /** Freigaben an andere Apps (teilen, öffnen) liegen hier, bis der nächste App-Start sie räumt. */
    const val SHARED = "shared"

    /** Inhalt einer .req-Datei → Befehl und Argumente. */
    fun parse(raw: String): List<String> = raw.removeSuffix("\u0000").split('\u0000').takeIf { it.firstOrNull()?.isNotEmpty() == true }.orEmpty()

    /** Nur Namen, die das Skript selbst vergibt: kein Pfad, keine versteckte Datei. */
    fun validId(id: String) = id.isNotEmpty() && id.length <= 80 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    /**
     * Standort-Anbieter, die mit der ungefähren Erlaubnis gehen, beste zuerst. GPS gibt es damit erst ab
     * Android 12; davor wirft Android eine SecurityException.
     */
    fun locationProviders(sdk: Int): List<String> = when {
        sdk >= 31 -> listOf("fused", "network", "gps")
        else -> listOf("network")
    }

    /** Pfad in einem freigegebenen Ordner: "Camera/2026/IMG.jpg" → ["Camera", "2026", "IMG.jpg"]; ".." ist nicht erlaubt. */
    fun splitPath(p: String): List<String>? {
        val parts = p.trim('/').split('/').filter { it.isNotEmpty() && it != "." }
        return if (parts.any { it == ".." }) null else parts
    }

    /** Anzeigename eines freigegebenen Ordners aus seiner Tree-ID ("primary:DCIM/Camera" → "Camera"). */
    fun folderName(treeDocId: String, taken: Collection<String>): String {
        val tail = treeDocId.substringAfter(':').trimEnd('/').substringAfterLast('/')
        val base = tail.ifEmpty { treeDocId.substringBefore(':').ifEmpty { "ordner" } }.replace('/', '_')
        if (base !in taken) return base
        var i = 2
        while ("$base-$i" in taken) i++
        return "$base-$i"
    }

    fun usage(enabled: Set<Area>): String = buildString {
        append("purr: das handy für linux, skripte und agents (antwort als json)\n\n")
        fun line(l: String) {
            // "befehl   beschreibung": Beschreibungen in einer Spalte, auch bei langen Befehlen
            val cmd = l.substringBefore("  ").trim()
            val about = l.substringAfter("  ").trim()
            append("  purr ").append(cmd.padEnd(32)).append(' ').append(about).append('\n')
        }
        line("version  version, befehle und was erlaubt ist")
        line("help  diese hilfe")
        for ((area, lines) in HELP) {
            append("\n[${area.label}]").append(if (area in enabled) "\n" else " aus, einschalten in kittylauncher → einstellungen → purr\n")
            for (l in lines) line(l)
        }
        append("\nexit-codes: 0 ok, 1 nichts zu sagen, 2 falsche argumente, 3 nicht erlaubt,\n")
        append("            4 kittylauncher antwortet nicht, 5 fehler, 6 gerade nicht (kittylauncher ist nicht vorne)\n")
    }

    private val HELP = listOf(
        Area.BASIS to listOf(
            "battery                      {level, charging, status, plugged, saver, temp, voltage, health, technology, cycles}",
            "notify <titel> [text]        benachrichtigung am handy",
            "share <datei>...             android-teilen-menü für die dateien",
            "open <url|datei>             in der passenden android-app öffnen",
            "clipboard                    zwischenablage lesen (nur wenn kittylauncher vorne ist)",
            "clipboard set <text>         zwischenablage setzen (oder: echo text | purr clipboard set)",
        ),
        Area.FILES to listOf(
            "folders                      freigegebene ordner: [{name}]",
            "ls [ordner[/pfad]]           inhalt: [{name, dir, size, modified}]",
            "get <ordner/pfad>... <ziel>  vom handy nach linux kopieren, wie cp -r",
            "put <datei>... <ordner[/pfad]>  von linux aufs handy kopieren, wie cp -r",
            "pick [ziel]                  android-dateiauswahl, kopiert nach ziel (standard ~/Downloads)",
        ),
        Area.LOCATION to listOf("location                     {lat, lon, accuracy (m), time, provider}, ungefähr"),
        Area.SENSORS to listOf(
            "steps                        {today, since, sinceBoot}: schritte heute",
            "environment                  {pressure (hPa), altitude (m), light (lux), temp (°C), humidity (%)}, null ohne sensor",
        ),
        Area.CALENDAR to listOf("calendar [tage]              termine ab jetzt, standard 7 tage"),
        Area.CONTACTS to listOf("contacts [suche]             [{name, phones, emails}], höchstens 50 (hinweis auf stderr, wenn es mehr gibt)"),
    )

    const val BLOCK_START = "<!-- purr: von kittylauncher verwaltet, wird bei jedem start neu geschrieben -->"
    const val BLOCK_END = "<!-- /purr -->"

    /** Was Agents über purr wissen sollen; landet in ihren Anleitungsdateien (CLAUDE.md, AGENTS.md). */
    val AGENT_TEXT = """
        |## Das Handy: `purr`
        |
        |Du läufst in Arch Linux auf einem Android-Handy (kittylauncher). Mit `purr` erreichst du das Handy,
        |die Antwort ist JSON. `purr help` zeigt alle Befehle und welche Bereiche der Mensch freigegeben hat.
        |
        |- `purr notify "titel" "text"`: Benachrichtigung, z. B. wenn eine lange Aufgabe fertig ist.
        |- `purr battery`, `purr location`, `purr steps`, `purr environment`, `purr calendar 7`, `purr contacts name`
        |- `purr share datei`, `purr open url-oder-datei`, `purr clipboard` / `purr clipboard set text`
        |- Handy-Dateien: `purr folders`, `purr ls Ordner`, `purr get Ordner/datei .`, `purr put datei Ordner`, `purr pick`
        |
        |Exit-Code 3 heißt: der Bereich ist aus oder Android erlaubt es nicht. Dann nicht weiter versuchen, sondern dem Menschen sagen, dass er
        |ihn in kittylauncher → Einstellungen → purr einschalten kann. Exit-Code 1: nichts zu sagen (kein Standort,
        |keine Datei). Exit-Code 6: erlaubt, geht aber nur, solange kittylauncher vorne ist; später nochmal versuchen.
        |`purr` fragt nie selbst nach Rechten.
    """.trimMargin()

    /** Setzt den verwalteten Block in [existing] ein oder ersetzt ihn; der Rest der Datei bleibt, wie er ist. */
    fun mergeBlock(existing: String?, text: String = AGENT_TEXT): String {
        val block = "$BLOCK_START\n$text\n$BLOCK_END\n"
        val old = existing.orEmpty()
        val s = old.indexOf(BLOCK_START)
        val e = old.indexOf(BLOCK_END, if (s >= 0) s else 0)
        if (s >= 0 && e > s) {
            val after = old.substring(e + BLOCK_END.length).removePrefix("\n")
            return old.substring(0, s) + block + after
        }
        if (old.isBlank()) return block
        return old.trimEnd('\n') + "\n\n" + block
    }

    /** Wohin die Anleitung für die Agents geht, relativ zum Home. */
    val AGENT_FILES = listOf(".claude/CLAUDE.md", ".config/opencode/AGENTS.md", ".codex/AGENTS.md")
}

/** Kleines JSON ohne org.json (das gibt es in Unit-Tests nicht). */
object Json {
    fun enc(v: Any?): String = buildString { write(this, v) }

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Int, is Long, is Short -> sb.append(v)
            is Double -> if (v.isNaN() || v.isInfinite()) sb.append("null") else sb.append(trim(v))
            is Float -> write(sb, v.toDouble())
            is Number -> sb.append(v)
            is String -> str(sb, v)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    str(sb, k.toString()); sb.append(':'); write(sb, x)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) { if (!first) sb.append(','); first = false; write(sb, x) }
                sb.append(']')
            }
            else -> str(sb, v.toString())
        }
    }

    private fun trim(d: Double): String = if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    private fun str(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        sb.append('"')
    }
}
