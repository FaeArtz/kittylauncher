package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr

/**
 * Unterseiten der Einstellungen. Auf [label] verweisen Hinweise im Launcher ("settings → microphone") und die
 * Antworten von purr: beim Umbenennen dort mitziehen.
 */
enum class SettingsPage(val id: String, label: String, group: String) {
    LOOK("look", "look", "appearance"),
    COLORS("colors", "colors and icons", "appearance"),
    HOME("home", "home and apps", "appearance"),
    AGENT("agent", "agent", "input"),
    MICROPHONE("microphone", "microphone", "input"),
    KEYBOARD("keyboard", "keyboard and gamepad", "input"),
    LINUX("linux", "linux", "linux and phone"),
    TERMUX("termux", "termux", "linux and phone"),
    FILES("files", "phone files", "linux and phone"),
    PURR("purr", "purr", "linux and phone"),
    PERMISSIONS("permissions", "permissions", "kittylauncher"),
    UPDATES("updates", "updates", "kittylauncher"),
    BACKUP("backup", "backup", "kittylauncher"),
    LAUNCHER("launcher", "launcher", "kittylauncher");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val groupEnglish = group
    val group: String get() = tr(groupEnglish)

    companion object {
        /** null = Übersicht. */
        fun byId(id: String?) = entries.firstOrNull { it.id == id }
    }
}
