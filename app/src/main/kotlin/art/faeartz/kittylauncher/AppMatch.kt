package art.faeartz.kittylauncher

import art.faeartz.kittylauncher.apps.LaunchItem

/**
 * Sortiert Apps für die Suchleiste: Linux-App, deren Befehl oder .desktop-ID genau die Eingabe ist
 * ("thunar" → Thunar, nicht "Thunar Einstellungen"), dann Treffer am Anfang vor Wortanfang vor Mitte
 * vor Stichwort, Groß/Kleinschreibung egal. Leere Suche gibt alles alphabetisch zurück.
 */
fun <T : LaunchItem> matchApps(apps: List<T>, query: String): List<T> {
    val q = query.trim().lowercase()
    val sorted = apps.sortedBy { it.label.lowercase() }
    if (q.isEmpty()) return sorted
    fun rank(a: T): Int? {
        val l = a.label.lowercase()
        return when {
            a is LaunchItem.LinuxApp && exactName(a, q) -> -1
            // Unsere Einstellungen vor Androids "Einstellungen": wer im Launcher danach sucht, meint meist die
            // des Launchers; Androids steht gleich darunter (Finn, 26.12.)
            a is LaunchItem.Settings && q.length >= 3 &&
                (l.split(' ').any { it.startsWith(q) } || a.keywords.any { it.lowercase().startsWith(q) }) -> -1
            // Dasselbe für "dateien"; bei "kittylauncher" bleiben die Einstellungen vorn
            a is LaunchItem.Files && q.length >= 3 && a.keywords.any { it.startsWith(q) } -> -1
            l.startsWith(q) -> 0
            l.split(' ', '-', '.').any { it.startsWith(q) } -> 1
            l.contains(q) -> 2
            a.keywords.any { it.lowercase().startsWith(q) } -> 3
            else -> null
        }
    }
    return sorted.mapNotNull { a -> rank(a)?.let { it to a } }.sortedBy { it.first }.map { it.second }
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
    for ((_, same) in items.groupBy { it.label.trim().lowercase() }) {
        if (same.size < 2) continue
        for (kind in same.groupBy { it is LaunchItem.LinuxApp }.values) {
            if (kind.size < 2) continue
            for (item in kind) when (item) {
                is LaunchItem.AndroidApp -> out[item] = item.packageName
                is LaunchItem.LinuxApp -> out[item] = item.entry.id
                else -> {}
            }
        }
    }
    return out
}
