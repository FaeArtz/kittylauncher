package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr

/**
 * Ordner im Drawer, für Android- und Linux-Apps gleich benannt. Reihenfolge = Anzeige. Die Namen der Einträge
 * stehen in den Einstellungen (zugeklappt, selbst verschoben): nicht umbenennen.
 */
enum class Group(label: String) {
    Communication("Communication"),
    Social("Social"),
    Internet("Internet"),
    Ai("AI"),
    Media("Music & video"),
    Games("Games"),
    Graphics("Photos & art"),
    Shopping("Shopping & food"),
    Money("Money"),
    Navigation("Travel"),
    Health("Health"),
    Office("Office"),
    Education("Learning"),
    Development("Development"),
    Tools("Tools"),
    System("System"),
    Other("Other");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)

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
    }
}
