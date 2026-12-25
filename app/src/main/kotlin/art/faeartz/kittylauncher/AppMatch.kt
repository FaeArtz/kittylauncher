package art.faeartz.kittylauncher

/** Eine startbare App, ohne Android-Typen, damit die Suche testbar bleibt. */
data class AppEntry(val label: String, val packageName: String, val activity: String)

/**
 * Sortiert Apps für die Suchleiste: Treffer am Wortanfang vor Treffern mittendrin,
 * Groß/Kleinschreibung egal. Leere Suche gibt alles alphabetisch zurück.
 */
fun matchApps(apps: List<AppEntry>, query: String): List<AppEntry> {
    val q = query.trim().lowercase()
    val sorted = apps.sortedBy { it.label.lowercase() }
    if (q.isEmpty()) return sorted
    fun rank(a: AppEntry): Int? {
        val l = a.label.lowercase()
        return when {
            l.startsWith(q) -> 0
            l.split(' ', '-', '.').any { it.startsWith(q) } -> 1
            l.contains(q) -> 2
            else -> null
        }
    }
    return sorted.mapNotNull { a -> rank(a)?.let { it to a } }.sortedBy { it.first }.map { it.second }
}
