package art.faeartz.kittylauncher.apps

import android.content.pm.ApplicationInfo

/** Ordner im Drawer, für Android- und Linux-Apps gleich benannt. Reihenfolge = Anzeige. */
enum class Group(val label: String) {
    Internet("Internet"),
    Communication("Kommunikation"),
    Office("Büro"),
    Graphics("Grafik"),
    Media("Multimedia"),
    Development("Entwicklung"),
    Games("Spiele"),
    Navigation("Navigation"),
    Education("Bildung"),
    Tools("Werkzeuge"),
    System("System"),
    Other("Sonstiges");

    companion object {
        /** freedesktop-Kategorien (Haupt- und wichtige Zusatzkategorien) → Gruppe; spezifische zuerst. */
        fun ofLinux(categories: List<String>): Group {
            val c = categories.toSet()
            return when {
                c.any { it in setOf("Chat", "InstantMessaging", "Email", "Telephony", "VideoConference", "IRCClient") } -> Communication
                "Game" in c -> Games
                "Development" in c || "IDE" in c -> Development
                "Network" in c || "WebBrowser" in c -> Internet
                "Office" in c -> Office
                "Graphics" in c -> Graphics
                c.any { it in setOf("AudioVideo", "Audio", "Video") } -> Media
                "Education" in c || "Science" in c -> Education
                "TerminalEmulator" in c || "Utility" in c || "TextEditor" in c -> Tools
                "System" in c || "Settings" in c -> System
                else -> Other
            }
        }

        /** ApplicationInfo.category (API 26+) → Gruppe. */
        fun ofAndroid(category: Int): Group = when (category) {
            ApplicationInfo.CATEGORY_GAME -> Games
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> Media
            ApplicationInfo.CATEGORY_IMAGE -> Graphics
            ApplicationInfo.CATEGORY_SOCIAL -> Communication
            ApplicationInfo.CATEGORY_NEWS -> Internet
            ApplicationInfo.CATEGORY_MAPS -> Navigation
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> Office
            ApplicationInfo.CATEGORY_ACCESSIBILITY -> System
            else -> Other
        }
    }
}
