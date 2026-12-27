package art.faeartz.kittylauncher

import art.faeartz.kittylauncher.apps.LaunchItem

/**
 * Sortiert Apps für die Suchleiste: Linux-App, deren Befehl oder .desktop-ID genau die Eingabe ist
 * ("thunar" → Thunar, nicht "Thunar Einstellungen"), dann Treffer am Anfang vor Wortanfang vor Mitte
 * vor Stichwort, Groß/Kleinschreibung und Akzente egal. Passt gar nichts, zählen ähnliche Namen ("chrmoe" → Chrome).
 * Leere Suche gibt alles alphabetisch zurück.
 */
fun <T : LaunchItem> matchApps(apps: List<T>, query: String): List<T> {
    val q = plain(query.trim())
    val sorted = apps.sortedBy { it.label.lowercase() }
    if (q.isEmpty()) return sorted
    fun rank(a: T): Int? {
        val l = plain(a.label)
        return when {
            a is LaunchItem.LinuxApp && exactName(a, q) -> -1
            // Unsere Einstellungen vor Androids "Einstellungen": wer im Launcher danach sucht, meint meist die
            // des Launchers; Androids steht gleich darunter
            a is LaunchItem.Settings && q.length >= 3 &&
                (l.split(' ').any { it.startsWith(q) } || a.keywords.any { it.lowercase().startsWith(q) }) -> -1
            // Dasselbe für "dateien"; bei "kittylauncher" bleiben die Einstellungen vorn
            a is LaunchItem.Files && q.length >= 3 && a.keywords.any { it.startsWith(q) } -> -1
            l.startsWith(q) -> 0
            l.split(*GAPS).any { it.startsWith(q) } -> 1
            l.contains(q) -> 2
            a.keywords.any { it.lowercase().startsWith(q) } -> 3
            else -> null
        }
    }
    val hits = sorted.mapNotNull { a -> rank(a)?.let { it to a } }
    // Nur einzelne Wörter: Sätze sind für den Agent
    return hits.ifEmpty { if (' ' in q) emptyList() else sorted.mapNotNull { a -> typo(plain(a.label), q)?.let { it to a } } }
        .sortedBy { it.first }.map { it.second }
}

private val GAPS = charArrayOf(' ', '-', '.')
private val ACCENTS = Regex("\\p{Mn}+")

/** Klein und ohne Akzente: "uber" findet "Über". */
private fun plain(s: String): String = ACCENTS.replace(java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD), "")

/** Wie weit [q] neben dem Namen oder einem Wort darin liegt; null = zu weit. Kurze Eingaben vertragen keinen Fehler. */
private fun typo(label: String, q: String): Int? {
    val most = when (q.length) { in 0..3 -> return null; in 4..6 -> 1; else -> 2 }
    return (label.split(*GAPS) + label).filter { it.length > 2 }.minOfOrNull { word ->
        // Auch mitten im Tippen: "chrmo" ist schon fast "chrom"
        minOf(distance(word, q), if (word.length > q.length && q.length >= 5) distance(word.take(q.length), q) else Int.MAX_VALUE)
    }?.takeIf { it <= most }
}

/** Fehlende, falsche, doppelte und vertauschte Buchstaben, je einer zählt eins. */
internal fun distance(a: String, b: String): Int {
    val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
    for (i in 1..a.length) for (j in 1..b.length) {
        d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
    }
    return d[a.length][b.length]
}

/**
 * Ist [q] genau "der Name" dieser App? Ja, wenn die .desktop-ID damit endet ("thunar", "org.kde.dolphin")
 * und der Befehl so heißt, oder der letzte Teil der ID es ist. "thunar --bulk-rename" in
 * thunar-bulk-rename.desktop zählt nicht als "thunar".
 */
private fun exactName(a: LaunchItem.LinuxApp, q: String): Boolean {
    val id = a.entry.id.lowercase()
    val cmd = a.entry.exec.trim().split(Regex("\\s+")).firstOrNull { !it.contains('=') && it != "env" }
        ?.substringAfterLast('/')?.lowercase()
    return id.substringAfterLast('.') == q || (cmd == q && id.endsWith(q))
}

/**
 * Zwei Apps mit gleichem Namen sind sonst nicht zu unterscheiden. Nur diese bekommen einen Zusatz:
 * Android-Apps ihr Paket, Linux-Apps ihre .desktop-Datei; gleicher Name über beide Welten reicht schon
 * der lila Marker, dann bekommt nur die Seite einen Zusatz, auf der es doppelt ist.
 */
fun duplicateHints(items: List<LaunchItem>): Map<LaunchItem, String> {
    val out = HashMap<LaunchItem, String>()
    for (i in items) if (i is LaunchItem.AndroidApp && i.profile != null) out[i] = i.profile
    for ((_, same) in items.groupBy { it.label.trim().lowercase() }) {
        if (same.size < 2) continue
        for (kind in same.groupBy { it is LaunchItem.LinuxApp }.values) {
            if (kind.size < 2) continue
            for (item in kind) when (item) {
                is LaunchItem.AndroidApp -> if (item.profile == null && kind.count { it is LaunchItem.AndroidApp && it.profile == null } > 1) out[item] = item.packageName
                is LaunchItem.LinuxApp -> out[item] = item.entry.id
                else -> {}
            }
        }
    }
    return out
}
