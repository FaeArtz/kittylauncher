package art.faeartz.kittylauncher

import art.faeartz.kittylauncher.apps.LaunchItem

/**
 * Sortiert Apps für die Suchleiste: Treffer am Anfang vor Wortanfang vor Mitte vor Stichwort,
 * Groß/Kleinschreibung egal. Leere Suche gibt alles alphabetisch zurück.
 */
fun <T : LaunchItem> matchApps(apps: List<T>, query: String): List<T> {
    val q = query.trim().lowercase()
    val sorted = apps.sortedBy { it.label.lowercase() }
    if (q.isEmpty()) return sorted
    fun rank(a: T): Int? {
        val l = a.label.lowercase()
        return when {
            l.startsWith(q) -> 0
            l.split(' ', '-', '.').any { it.startsWith(q) } -> 1
            l.contains(q) -> 2
            a.keywords.any { it.lowercase().startsWith(q) } -> 3
            else -> null
        }
    }
    return sorted.mapNotNull { a -> rank(a)?.let { it to a } }.sortedBy { it.first }.map { it.second }
}
