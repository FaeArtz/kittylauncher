package art.faeartz.kittylauncher.owl

/**
 * Schalter eines Widgets im Kachel-Menü: `state sway = true persist // switch: the wax follows your phone`.
 * Ein Kommentar, damit andere OWL-Programme das Widget trotzdem laden.
 */
data class Switch(val name: String, val default: Boolean, val label: String) {
    companion object {
        private val LINE = Regex("""^[ \t]*state[ \t]+(\w+)[ \t]*=[ \t]*(true|false)[ \t]+persist[ \t]*//[ \t]*switch:[ \t]*(\S.*)$""", RegexOption.MULTILINE)
        fun of(source: String): List<Switch> = LINE.findAll(source).map { Switch(it.groupValues[1], it.groupValues[2] == "true", it.groupValues[3].trim().take(60)) }.take(8).toList()
    }
}
