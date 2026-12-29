package art.faeartz.kittylauncher.icons

import art.faeartz.kittylauncher.apps.Group

/** Welche App welches Pixel-Symbol bekommt. Nur Apps, die jedes Handy hat; Marken behalten ihr eigenes, verpixeltes Zeichen. */
object PixelApps {
    /** Symbol einer Android-App oder null. Die Aktivität zählt mit: bei Huawei sind Telefon und Kontakte dieselbe App. */
    fun android(pkg: String, activity: String? = null): String? {
        if (pkg in CONTACTS) return if (activity.orEmpty().contains("dial", ignoreCase = true)) "phone" else "contacts"
        return PACKAGES[pkg]
    }

    /** Symbol nach Namen, für Linux-Apps: "org.gnome.Calculator" findet "calculator". */
    fun named(vararg candidates: String?): String? = candidates.filterNotNull().firstNotNullOfOrNull { c ->
        val n = c.substringAfterLast('/').lowercase()
        WORDS.firstOrNull { (word, _) -> word in n }?.second
    }

    /** Symbol für die Art der App, wenn ihr eigenes Zeichen in so wenigen Kästchen nicht zu erkennen ist. */
    fun group(g: Group): String = when (g) {
        Group.Communication, Group.Social -> "messages"
        Group.Internet -> "browser"
        Group.Ai -> "spark"
        Group.Media -> "video"
        Group.Games -> "games"
        Group.Graphics -> "gallery"
        Group.Shopping -> "cart"
        Group.Money -> "wallet"
        Group.Navigation -> "maps"
        Group.Health -> "heart"
        Group.Office -> "notes"
        Group.Education -> "book"
        Group.Development -> "terminal"
        Group.Tools -> "wrench"
        Group.System -> "settings"
        Group.Other -> "kitty"
    }

    private val CONTACTS = setOf("com.android.contacts", "com.huawei.contacts", "com.hihonor.contacts", "com.samsung.android.app.contacts", "com.google.android.contacts")

    private val PACKAGES: Map<String, String> = listOf(
        "phone" to "com.android.dialer com.google.android.dialer com.samsung.android.dialer com.android.phone",
        "messages" to "com.android.mms com.android.messaging com.google.android.apps.messaging com.samsung.android.messaging com.huawei.message",
        "mail" to "com.android.email com.huawei.email com.samsung.android.email.provider",
        "camera" to "com.android.camera com.android.camera2 com.huawei.camera com.google.android.GoogleCamera com.sec.android.app.camera",
        "gallery" to "com.android.gallery3d com.huawei.photos com.sec.android.gallery3d com.miui.gallery",
        "browser" to "com.android.browser com.huawei.browser com.sec.android.app.sbrowser",
        "settings" to "com.android.settings",
        "music" to "com.android.music com.android.mediacenter com.huawei.music com.sec.android.app.music",
        "video" to "com.huawei.himovie com.huawei.himovie.overseas com.samsung.android.video",
        "calendar" to "com.android.calendar com.google.android.calendar com.huawei.calendar com.samsung.android.calendar",
        "clock" to "com.android.deskclock com.google.android.deskclock com.huawei.deskclock com.sec.android.app.clockpackage",
        "files" to "com.android.documentsui com.google.android.documentsui com.huawei.filemanager com.huawei.hidisk com.sec.android.app.myfiles com.google.android.apps.nbu.files",
        "calculator" to "com.android.calculator2 com.google.android.calculator com.huawei.calculator com.sec.android.app.popupcalculator",
        "store" to "com.android.vending com.huawei.appmarket org.fdroid.fdroid com.sec.android.app.samsungapps",
        "notes" to "com.example.android.notepad com.huawei.notepad com.samsung.android.app.notes com.google.android.keep",
        "weather" to "com.huawei.android.totemweather com.sec.android.daemonapp",
        "download" to "com.android.providers.downloads.ui",
        "wallet" to "com.google.android.apps.walletnfcrel com.huawei.wallet",
        "heart" to "com.huawei.health com.sec.android.app.shealth",
        "terminal" to "com.termux",
        "mic" to "com.android.soundrecorder com.sec.android.app.voicenote com.google.android.apps.recorder",
        "shield" to "com.huawei.systemmanager com.miui.securitycenter",
        "key" to "com.kunzisoft.keepass.libre com.kunzisoft.keepass.free",
    ).flatMap { (icon, list) -> list.split(' ').map { it to icon } }.toMap()

    /** Der Reihe nach: das genauere Wort zuerst. */
    private val WORDS = listOf(
        "terminal" to "terminal", "konsole" to "terminal", "alacritty" to "terminal", "kitty" to "terminal", "calculator" to "calculator", "kcalc" to "calculator",
        "calendar" to "calendar", "clock" to "clock", "nautilus" to "files", "dolphin" to "files", "thunar" to "files", "file-manager" to "files", "files" to "files",
        "mail" to "mail", "music" to "music", "video" to "video", "camera" to "camera", "image" to "gallery", "photo" to "gallery", "browser" to "browser",
        "keepass" to "key", "password" to "key", "krita" to "palette", "gimp" to "palette", "inkscape" to "palette", "monitor" to "chart", "htop" to "chart",
        "volume" to "headphones", "pavucontrol" to "headphones", "record" to "mic", "office" to "notes",
        "software" to "store", "settings" to "settings", "weather" to "weather", "maps" to "maps", "notes" to "notes", "editor" to "notes", "game" to "games",
    )
}
