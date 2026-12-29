package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr

/**
 * Alles, was die App von Android darf oder dürfen möchte, in Worten. Ein Test vergleicht das mit dem Manifest:
 * was dort dazukommt, muss auch hier stehen.
 */
enum class Permission(label: String, why: String, vararg val names: String) {
    NOTIFICATIONS("notifications", "\"linux is running\", cat reminders, updates, and purr notify", "POST_NOTIFICATIONS"),
    BATTERY("no battery limits", "android otherwise stops linux in the background after a while", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"),
    MICROPHONE("microphone", "only listens while the microphone in the bar is on", "RECORD_AUDIO"),
    CALENDAR("calendar", "calendar widget, and purr if you switch it on. read only", "READ_CALENDAR"),
    CONTACTS("contacts", "only for purr, if you switch it on. read only", "READ_CONTACTS"),
    LOCATION("rough location", "only for purr, if you switch it on", "ACCESS_COARSE_LOCATION"),
    ACTIVITY("physical activity", "step counter, only for purr, if you switch it on", "ACTIVITY_RECOGNITION"),
    STORAGE("all files", "only if you share the whole storage with linux", "MANAGE_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"),
    INSTALL("install apps", "only for updates of kittylauncher itself", "REQUEST_INSTALL_PACKAGES"),
    TERMUX("run commands in termux", "only if you use termux", "RUN_COMMAND"),
    READ_NOTIFICATIONS("read notifications", "what is playing for the song widget, and dots on app icons"),
    LOCK("lock the screen", "only if a gesture should lock the phone. it can't read the screen"),
    SCREEN("screen control", "lets agents read and tap, only in what you allow under purr");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val whyEnglish = why
    val why: String get() = tr(whyEnglish)

    /**
     * Seite, auf der man es zuerst einschalten muss, sonst null. Androids Bedienungshilfen zeigen diese beiden Dienste
     * nur, solange sie gebraucht werden: vorher dorthin zu schicken endet vor einer Liste ohne Eintrag.
     */
    fun firstStep(lockGesture: Boolean, screenArea: Boolean): SettingsPage? = when (this) {
        LOCK -> SettingsPage.HOME.takeIf { !lockGesture }
        SCREEN -> SettingsPage.PURR.takeIf { !screenArea }
        else -> null
    }

    companion object {
        /** Erteilt Android ohne Rückfrage: Name im Manifest und wofür. */
        val QUIET = linkedMapOf(
            "INTERNET" to "updates, widget store, linux setup, widgets that load something",
            "FOREGROUND_SERVICE" to "keeps linux running", "FOREGROUND_SERVICE_SPECIAL_USE" to "keeps linux running",
            "WAKE_LOCK" to "linux with the screen off: during the setup, later only if you switch it on",
            "VIBRATE" to "vibration in widgets", "EXPAND_STATUS_BAR" to "swipe down opens the notifications",
            "RECEIVE_BOOT_COMPLETED" to "cat reminders after a restart",
            "USE_EXACT_ALARM" to "cat reminders on time", "SCHEDULE_EXACT_ALARM" to "cat reminders on time",
            "REQUEST_DELETE_PACKAGES" to "uninstall in the app menu, android asks you first",
        )
    }
}
