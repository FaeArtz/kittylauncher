package art.faeartz.kittylauncher.gesture

/** Was eine Geste auf der Startseite macht. Gespeichert als Text: [id], bei [APP] mit dem Schlüssel der App dahinter. */
enum class Gesture(val id: String, val label: String) {
    NONE("none", "nothing"),
    NOTIFICATIONS("notifications", "notifications"),
    SEARCH("search", "search"),
    APPS("apps", "app list"),
    AGENT("agent", "pick an agent"),
    SPEAK("speak", "speak"),
    LOCK("lock", "lock the screen"),
    APP("app", "open an app");

    companion object {
        fun of(text: String?): Gesture = entries.firstOrNull { it.id == text?.substringBefore(':') } ?: NONE

        fun app(key: String) = "${APP.id}:$key"

        /** Schlüssel der App (LaunchItem.key); null, solange keine gewählt ist. */
        fun appKey(text: String?): String? = text?.takeIf { of(it) == APP && ':' in it }?.substringAfter(':')?.takeIf { it.isNotEmpty() }
    }
}
