package art.faeartz.kittylauncher.ui

import android.app.WallpaperManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.apps.Prefs
import kotlinx.coroutines.launch

/** Setzt das gewählte Theme überall: [Palette] (Launcher, Widgets) und Terminal im Rust-Kern. */
class ThemeControl(private val context: Context, private val prefs: Prefs) {
    private val manager get() = WallpaperManager.getInstance(context)
    private val onColors = WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0 && prefs.theme == Themes.WALLPAPER) apply()
    }

    fun start() {
        apply()
        // Live-Hintergründe und Wechsel: Farben ziehen mit, solange das Wallpaper-Theme gewählt ist
        runCatching { manager.addOnColorsChangedListener(onColors, Handler(Looper.getMainLooper())) }
    }

    fun choose(id: String) { prefs.chooseTheme(id); apply() }

    fun chooseBlack(on: Boolean) { prefs.chooseDeepBlack(on); apply() }

    /** Eigenes Theme sofort zeigen; gespeichert wird erst mit [save], also beim Loslassen des Reglers. */
    fun mix(r: Recipe, save: Boolean) {
        if (save) { prefs.saveOwnTheme(r); choose(Themes.OWN) } else show(r.theme())
    }

    /** Nächstes fertiges Theme, für das Tastenkürzel. */
    fun next() {
        val ids = Themes.ready.map { it.id } + Themes.WALLPAPER + listOfNotNull(Themes.OWN.takeIf { prefs.ownTheme != null })
        choose(ids[(ids.indexOf(prefs.theme) + 1) % ids.size])
    }

    /** Null, wenn Android keine Farben nennt (manche Live-Hintergründe). */
    fun wallpaper(): Theme? = runCatching { manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()?.let {
        Themes.fromWallpaper(it.primaryColor.toArgb(), it.secondaryColor?.toArgb(), it.tertiaryColor?.toArgb())
    }

    private fun show(theme: Theme) {
        val t = if (prefs.deepBlack) theme.deepBlack() else theme
        if (Native.loaded) runCatching { Native.termPalette(t.terminal()) }
        Palette.theme = t
    }

    private fun apply() {
        show(when (prefs.theme) {
            Themes.WALLPAPER -> wallpaper()
            Themes.OWN -> prefs.ownTheme?.theme()
            else -> Themes.byId(prefs.theme)
        } ?: Themes.finnTerm)
        art.faeartz.kittylauncher.cover.CoverWidget.refresh(context)
        (context as? art.faeartz.kittylauncher.KittyApp)?.let { it.scope.launch(kotlinx.coroutines.Dispatchers.IO) { it.dressLinux() } }
    }
}
