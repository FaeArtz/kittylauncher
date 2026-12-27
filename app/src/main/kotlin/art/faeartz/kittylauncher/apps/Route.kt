package art.faeartz.kittylauncher.apps

/** Was Enter in der Leiste tut. */
sealed interface Route {
    data class Open(val item: LaunchItem) : Route
    data class Ask(val text: String) : Route
    /** Eine Rechnung: Enter kopiert das Ergebnis. */
    data class Copy(val text: String) : Route
    data object Nothing : Route
    /** "tx befehl": einmalig in Termux; leerer Befehl = Termux öffnen. */
    data class Termux(val command: String) : Route
}

/** Präfix in der Leiste für einen Befehl in Termux. */
const val TERMUX_PREFIX = "tx"

/**
 * Kurze Eingaben, die eine App treffen, öffnen sie; Sätze (ab drei Wörtern) oder Eingaben ohne Treffer
 * gehen an den Agent. Ein Fragezeichen am Ende ist immer eine Frage.
 */
fun route(query: String, matches: List<LaunchItem>, answer: String? = Calc.answer(query)): Route {
    val q = query.trim()
    if (q.isEmpty()) return Route.Nothing
    // Manche Tastaturen machen daraus "Tx" oder "TX"
    if (q.equals(TERMUX_PREFIX, ignoreCase = true)) return Route.Termux("")
    if (q.startsWith("$TERMUX_PREFIX ", ignoreCase = true)) return Route.Termux(q.drop(TERMUX_PREFIX.length).trim())
    val words = q.split(Regex("\\s+")).size
    val first = matches.firstOrNull()
    return when {
        answer != null && first?.label?.equals(q, ignoreCase = true) != true -> Route.Copy(answer)
        q.endsWith("?") -> Route.Ask(q)
        first != null && words <= 2 -> Route.Open(first)
        else -> Route.Ask(q)
    }
}
