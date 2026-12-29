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
import kotlinx.coroutines.launch

/** Hält, was eine Activity überleben muss (Setup läuft weiter, wenn man das Handy dreht oder aufklappt). */
class KittyApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val proot by lazy {
        Proot(File(applicationInfo.nativeLibraryDir), filesDir,
            guestScripts = { GUEST_SCRIPTS.associateWith { name -> assets.open("guest/$name").bufferedReader().use { it.readText() } } },
            afterPrepare = {
                art.faeartz.kittylauncher.purr.PurrAgents.write(it)
                handy.applyLinks()
                // Nach einem App-Update kann ein neuer Treiber beiliegen
                if (prefs.gpu) installGpu(it.rootfs)
                dressLinux()
            },
            gpu = { prefs.gpu },
            look = { prefs.linuxLook },
        )
    }
    /** Nicht jede Fassung bringt den Treiber mit (F-Droid). */
    val gpuVersion: String? by lazy { runCatching { assets.open("gpu/version").bufferedReader().use { it.readText() } }.getOrNull() }
    fun installGpu(rootfs: File) {
        art.faeartz.kittylauncher.linux.Gpu.install(rootfs, gpuVersion ?: return) { assets.open("gpu/$it") }
    }
    /** Farben der Linux-Fenster an Theme und Einstellung anpassen; offene Programme übernehmen sie beim nächsten Start. */
    @Synchronized fun dressLinux() {
        if (proot.installed) runCatching { prefs.linuxLook.apply(proot.rootfs, proot.home, art.faeartz.kittylauncher.ui.Palette.theme) }
    }
    val bootstrap by lazy { Bootstrap(proot, cacheDir) }
    /** Die Paketauswahl (assets/packages.json, scripts/package-sizes.py). */
    val packageGroups by lazy { art.faeartz.kittylauncher.linux.Packages.parse(assets.open("packages.json").bufferedReader().use { it.readText() }) }
    val termux by lazy { art.faeartz.kittylauncher.termux.Termux(this) }
    val prefs by lazy { art.faeartz.kittylauncher.apps.Prefs(this) }
    val apps by lazy { art.faeartz.kittylauncher.apps.AppRepository(this) }
    val wayland by lazy { art.faeartz.kittylauncher.wayland.WaylandHost(this) }
    val sound by lazy { art.faeartz.kittylauncher.sound.LinuxSound(this) }
    val widgets by lazy { art.faeartz.kittylauncher.owl.Widgets(this) }
    val androidWidgets by lazy { art.faeartz.kittylauncher.owl.AndroidWidgets(this) }
    val terminals by lazy { art.faeartz.kittylauncher.terminal.TileTerminals(this) }
    val pets by lazy { art.faeartz.kittylauncher.pet.Pets(this) }
    val cats by lazy { art.faeartz.kittylauncher.cats.Cats(this) }
    val purrPrefs by lazy { art.faeartz.kittylauncher.purr.PurrPrefs(this) }
    val purr by lazy { art.faeartz.kittylauncher.purr.PurrBridge(this, scope) }
    val handy by lazy { art.faeartz.kittylauncher.files.HandyFiles(this) }

    val themes by lazy { art.faeartz.kittylauncher.ui.ThemeControl(this, prefs) }
    val voice by lazy { art.faeartz.kittylauncher.voice.Voice(this) }
    val screenPrefs by lazy { art.faeartz.kittylauncher.screen.ScreenPrefs(this) }
    val screen by lazy { art.faeartz.kittylauncher.screen.ScreenCommands(this) }
    val backups by lazy { art.faeartz.kittylauncher.backup.Backups(this) }
    val updates by lazy { art.faeartz.kittylauncher.update.Updates(this) }

    /** Linux-Programm aus dem Assistenten: die Startseite startet es, damit seine Fenster aufgehen dürfen. */
    var openOnHome: art.faeartz.kittylauncher.apps.LaunchItem? = null

    override fun onCreate() {
        super.onCreate()
        // Vor allem, was Einstellungen liest
        art.faeartz.kittylauncher.backup.Backups.applyStaged(this)
        // Halten Compose-Zustand: entstünden sie erst nebenbei in einem anderen Thread, während ein Fenster sich
        // aufbaut, stürzt es ab ("Reading a state that was created after the snapshot was taken")
        art.faeartz.kittylauncher.ui.Lang.use(this, prefs.lang)
        prefs; purrPrefs; handy; updates; voice; voice.models; screenPrefs; terminals
        themes.start()
        purr.start()
        // Erinnerungen neu stellen: nach einem Absturz oder erzwungenen Stopp sind die Wecker weg
        scope.launch { cats.sync() }
        // Die Geste kann aus einem Backup kommen, dann hat noch niemand den Dienst dazu eingeschaltet
        scope.launch { art.faeartz.kittylauncher.gesture.LockService.setAvailable(this@KittyApp, prefs.locks) }
        // "Linux" im Teilen-Menü nur, solange Linux eingerichtet ist
        scope.launch {
            bootstrap.state.collect { art.faeartz.kittylauncher.files.ShareToLinuxActivity.setEnabled(this@KittyApp, it is Bootstrap.State.Done) }
        }
        // Neue Linux-Fenster dürfen nur aus einer sichtbaren Activity gestartet werden, sonst per Benachrichtigung.
        // Hier zentral, damit es für jede Activity gilt (auch den Homescreen) und beim Verlassen wieder endet.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { wayland.foreground = WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) {
                if (wayland.foreground?.get() === activity) wayland.foreground = null
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            private var started = 0
            override fun onActivityStarted(activity: Activity) = art.faeartz.kittylauncher.linux.LiveProcWriter.setShown(++started > 0)
            override fun onActivityStopped(activity: Activity) {
                art.faeartz.kittylauncher.linux.LiveProcWriter.setShown(--started > 0)
                if (started == 0) art.faeartz.kittylauncher.owl.ShaderGuard.left()
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}

/** Hilfsskripte aus assets/guest, die prepare() nach /usr/local/bin im Gast legt. */
val GUEST_SCRIPTS = listOf("kitty-mirrors", "kitty-aur", "bwrap", "purr", "kitty-claude")
