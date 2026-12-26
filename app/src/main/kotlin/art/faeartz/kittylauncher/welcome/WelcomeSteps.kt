package art.faeartz.kittylauncher.welcome

/** Die Schritte der Begrüßung, in dieser Reihenfolge. Jeder lässt sich überspringen. */
enum class WelcomeStep(val title: String) {
    Hello("hallo"),
    Launcher("standard-launcher"),
    Look("aussehen"),
    Agent("agent"),
    Permissions("berechtigungen"),
    Linux("linux"),
    ;

    val next: WelcomeStep? get() = entries.getOrNull(ordinal + 1)
    val previous: WelcomeStep? get() = entries.getOrNull(ordinal - 1)
    val isLast: Boolean get() = next == null

    companion object {
        fun byName(name: String?): WelcomeStep = entries.firstOrNull { it.name == name } ?: Hello

        /** Befehl, der Androids Phantom-Process-Killer abschaltet (braucht adb oder die Entwickleroptionen). */
        const val PHANTOM_ADB = "adb shell settings put global settings_enable_monitor_phantom_procs false"
    }
}
