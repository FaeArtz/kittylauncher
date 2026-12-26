package art.faeartz.kittylauncher

import android.app.Activity
import android.app.Application
import android.os.Bundle
import art.faeartz.kittylauncher.linux.Bootstrap
import art.faeartz.kittylauncher.linux.Proot
import java.io.File
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers

/** Hält, was eine Activity überleben muss (Setup läuft weiter, wenn man das Handy dreht oder aufklappt). */
class KittyApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val proot by lazy {
        Proot(File(applicationInfo.nativeLibraryDir), filesDir) {
            GUEST_SCRIPTS.associateWith { name -> assets.open("guest/$name").bufferedReader().use { it.readText() } }
        }
    }
    val bootstrap by lazy { Bootstrap(proot, cacheDir) }
    /** Die Paketauswahl (assets/packages.json, scripts/package-sizes.py). */
    val packageGroups by lazy { art.faeartz.kittylauncher.linux.Packages.parse(assets.open("packages.json").bufferedReader().use { it.readText() }) }
    val termux by lazy { art.faeartz.kittylauncher.termux.Termux(this) }
    val prefs by lazy { art.faeartz.kittylauncher.apps.Prefs(this) }
    val apps by lazy { art.faeartz.kittylauncher.apps.AppRepository(this) }
    val wayland by lazy { art.faeartz.kittylauncher.wayland.WaylandHost(this) }
    val widgets by lazy { art.faeartz.kittylauncher.owl.Widgets(this) }

    override fun onCreate() {
        super.onCreate()
        // Neue Linux-Fenster dürfen nur aus einer sichtbaren Activity gestartet werden, sonst per Benachrichtigung.
        // Hier zentral, damit es für jede Activity gilt (auch den Homescreen) und beim Verlassen wieder endet.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { wayland.foreground = WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) {
                if (wayland.foreground?.get() === activity) wayland.foreground = null
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}

/**
 * Sprache für Datum und Widgets. Die Oberfläche gibt es nur auf Deutsch; folgten Datum und Widgets der
 * Gerätesprache, stünde auf einem englischen Handy "Saturday, 26. December" neben deutschen Knöpfen.
 */
val UI_LOCALE: java.util.Locale = java.util.Locale.GERMAN

/** Hilfsskripte aus assets/guest, die prepare() nach /usr/local/bin im Gast legt. */
val GUEST_SCRIPTS = listOf("kitty-mirrors", "kitty-aur", "bwrap")
