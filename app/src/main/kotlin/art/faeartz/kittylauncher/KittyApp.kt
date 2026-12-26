package art.faeartz.kittylauncher

import android.app.Application
import art.faeartz.kittylauncher.linux.Bootstrap
import art.faeartz.kittylauncher.linux.Proot
import java.io.File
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
    val prefs by lazy { art.faeartz.kittylauncher.apps.Prefs(this) }
    val apps by lazy { art.faeartz.kittylauncher.apps.AppRepository(this) }
    val wayland by lazy { art.faeartz.kittylauncher.wayland.WaylandHost(this) }
    val widgets by lazy { art.faeartz.kittylauncher.owl.Widgets(this) }
}

/** Hilfsskripte aus assets/guest, die prepare() nach /usr/local/bin im Gast legt. */
val GUEST_SCRIPTS = listOf("kitty-mirrors", "kitty-aur")
