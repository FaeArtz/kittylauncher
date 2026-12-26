package art.faeartz.kittylauncher.ui

import android.app.WallpaperManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.apps.Prefs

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

    /** Nächstes fertiges Theme, für das Tastenkürzel. */
    fun next() {
        val ids = Themes.ready.map { it.id } + Themes.WALLPAPER
        choose(ids[(ids.indexOf(prefs.theme) + 1) % ids.size])
    }

    /** Null, wenn Android keine Farben nennt (manche Live-Hintergründe). */
    fun wallpaper(): Theme? = runCatching { manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()?.let {
        Themes.fromWallpaper(it.primaryColor.toArgb(), it.secondaryColor?.toArgb(), it.tertiaryColor?.toArgb())
    }

    private fun apply() {
        val t = (if (prefs.theme == Themes.WALLPAPER) wallpaper() else Themes.byId(prefs.theme)) ?: Themes.finnTerm
        if (Native.loaded) runCatching { Native.termPalette(t.terminal()) }
        Palette.theme = t
        art.faeartz.kittylauncher.cover.CoverWidget.refresh(context)
    }
}
