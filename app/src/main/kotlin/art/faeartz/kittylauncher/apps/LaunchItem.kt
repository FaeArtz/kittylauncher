package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.linux.DesktopEntry

/** Alles, was die Leiste, der Drawer und die Favoriten starten können. */
sealed interface LaunchItem {
    val label: String
    val group: Group
    /** Stabiler Schlüssel für Favoriten. */
    val key: String
    /** Zusätzliche Suchbegriffe. */
    val keywords: List<String> get() = emptyList()

    /** [user] ist 0 für die eigenen Apps, sonst die Nummer des Profils (Arbeit, zweites WhatsApp), das [profile] benennt. */
    data class AndroidApp(override val label: String, val packageName: String, val activity: String, override val group: Group,
        val user: Long = 0, val profile: String? = null) : LaunchItem {
        override val key get() = "a:$packageName/$activity" + if (user == 0L) "" else "@$user"
        override val keywords get() = listOfNotNull(profile)
    }

    data class LinuxApp(val entry: DesktopEntry) : LaunchItem {
        override val label get() = entry.name
        override val group get() = Group.ofLinux(entry.categories)
        override val key get() = "l:${entry.id}"
        override val keywords get() = entry.keywords
    }

    data object Terminal : LaunchItem {
        override val label get() = tr("Terminal")
        override val group = Group.Tools
        override val key = "t:terminal"
        override val keywords = listOf("shell", "bash", "konsole")
    }

    data object TermuxApp : LaunchItem {
        override val label = "Termux"
        override val group = Group.Tools
        override val key = "t:termux"
        override val keywords = listOf("termux", "shell", "tx")
    }

    /** Skript aus Termux' ~/.shortcuts. */
    data class TermuxShortcut(val shortcut: art.faeartz.kittylauncher.termux.TermuxShortcut) : LaunchItem {
        override val label get() = shortcut.name
        override val group get() = Group.Tools
        override val key get() = "x:${shortcut.path}"
        override val keywords get() = listOf("termux", "shortcut")
    }

    data object Files : LaunchItem {
        override val label get() = tr("kittylauncher Files")
        override val group = Group.Tools
        override val key = "t:files"
        override val keywords = listOf("dateien", "files", "ordner", "handy", "phone", "folders")
    }

    data object Settings : LaunchItem {
        override val label get() = tr("kittylauncher Settings")
        override val group = Group.System
        override val key = "t:settings"
        override val keywords = listOf("settings", "einstellungen", "optionen")
    }
}

/** Favoriten als Schlüsselliste; höchstens [MAX]. */
object Favorites {
    const val MAX = 6
    fun toggle(current: List<String>, key: String): List<String> =
        if (key in current) current - key else (current + key).take(MAX)
    /** Tauscht mit dem Nachbarn unter den sichtbaren ([shown]); Favoriten ohne App bleiben unbemerkt, wo sie sind. */
    fun move(current: List<String>, key: String, by: Int, shown: List<String>): List<String> {
        val other = shown.getOrNull(shown.indexOf(key).takeIf { it >= 0 }?.plus(by) ?: return current) ?: return current
        return current.map { if (it == key) other else if (it == other) key else it }
    }
    fun resolve(keys: List<String>, items: List<LaunchItem>): List<LaunchItem> {
        val byKey = items.associateBy { it.key }
        return keys.mapNotNull { byKey[it] }
    }
}
