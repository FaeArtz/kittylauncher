package art.faeartz.kittylauncher.welcome

import art.faeartz.kittylauncher.ui.tr

/** Die Schritte der Begrüßung, in dieser Reihenfolge. Jeder lässt sich überspringen. */
enum class WelcomeStep(title: String) {
    Hello("hello"),
    Launcher("default launcher"),
    Look("look"),
    Agent("agent"),
    Permissions("permissions"),
    Linux("linux"),
    ;
    private val titleEnglish = title
    val title: String get() = tr(titleEnglish)

    fun next(restored: Boolean = false): WelcomeStep? = steps(restored).firstOrNull { it.ordinal > ordinal }
    fun previous(restored: Boolean = false): WelcomeStep? = steps(restored).lastOrNull { it.ordinal < ordinal }

    companion object {
        /** Nach einer Wiederherstellung sind Aussehen und Agent schon beantwortet; was an diesem Handy hängt, fehlt noch. */
        fun steps(restored: Boolean): List<WelcomeStep> = entries.filter { !restored || it != Look && it != Agent }

        fun byName(name: String?): WelcomeStep = entries.firstOrNull { it.name == name } ?: Hello

        /** Befehl, der Androids Phantom-Process-Killer abschaltet (braucht adb oder die Entwickleroptionen). */
        const val PHANTOM_ADB = "adb shell settings put global settings_enable_monitor_phantom_procs false"
    }
}
