package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.ui.Theme
import java.io.File
import java.nio.file.Files

/**
 * Aussehen der Linux-Fenster: hell, wie Programme es mitbringen, dunkel, oder in den Farben des Launchers.
 *
 * Dunkel sagt GTK eine Datei in /etc (eine eigene settings.ini in ~/.config gewinnt), Farben stehen in ~/.config/gtk-*.
 * Beides wird nur angelegt, wo noch nichts liegt, und nur entfernt, was von hier kommt ([MARK]).
 */
enum class GuestLook(val id: String, label: String, about: String) {
    THEME("theme", "colors of your theme", "gtk apps like thunar match the launcher, others are dark"),
    DARK("dark", "dark", "the dark version every app brings along"),
    PLAIN("plain", "as they come", "mostly white");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val aboutEnglish = about
    val about: String get() = tr(aboutEnglish)

    /** Zusätzliche Umgebung; wer im Linux selbst etwas setzt, gewinnt. */
    fun env(): Map<String, String> = if (this == PLAIN) emptyMap() else mapOf(
        // libadwaita fragt sonst einen Portal-Dienst, den es hier nicht gibt
        "ADW_DEBUG_COLOR_SCHEME" to "prefer-dark",
        // Qt nimmt die Farben von GTK, wenn es installiert ist, sonst bleibt es bei seinen
        "QT_QPA_PLATFORMTHEME" to "gtk3",
    )

    fun apply(rootfs: File, home: String, theme: Theme) {
        if (!File(rootfs, "etc").isDirectory) return
        for (v in listOf("3.0", "4.0")) {
            put(rootfs, "etc/gtk-$v/settings.ini", if (this == PLAIN) null else "# $MARK\n[Settings]\ngtk-application-prefer-dark-theme=1\n")
            put(rootfs, "${home.removePrefix("/")}/.config/gtk-$v/gtk.css", if (this == THEME) "/* $MARK */\n" + (if (v == "3.0") gtk3(theme) else gtk4(theme)) else null)
        }
    }

    companion object {
        const val MARK = "from kittylauncher, rewritten when you change your theme. delete this line to keep your own version"
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: THEME

        private fun put(root: File, path: String, text: String?) {
            val f = File(root, path)
            // Links zeigen im Gast woanders hin als hier; eigene Dotfiles bleiben so auch in Ruhe
            var p: File = root
            for (part in path.split('/')) { p = File(p, part); if (Files.isSymbolicLink(p.toPath())) return }
            val now = if (f.isFile) f.readText() else null
            if (now == text || now != null && MARK !in now) return
            if (text == null) f.delete() else { f.parentFile?.mkdirs(); f.writeText(text) }
        }

        private fun hex(c: Int) = "#%06x".format(c and 0xffffff)

        /** GTK 3 hat seine Farben fest eingebaut, darum bekommen die großen Flächen eigene Regeln. */
        fun gtk3(t: Theme): String {
            val bg = hex(t.background); val card = hex(t.surface); val high = hex(t.surfaceHigh); val line = hex(t.selection)
            val fg = hex(t.foreground); val dim = hex(t.dim); val accent = hex(t.accentDeep)
            return """
                |@define-color theme_bg_color $card;
                |@define-color theme_fg_color $fg;
                |@define-color theme_base_color $bg;
                |@define-color theme_text_color $fg;
                |@define-color theme_selected_bg_color $accent;
                |@define-color theme_selected_fg_color #ffffff;
                |@define-color borders $line;
                |window, .background, dialog, notebook > stack, .sidebar, placessidebar, statusbar, actionbar > revealer > box, toolbar, menubar,
                |notebook > header, paned > separator, searchbar > revealer > box, infobar > revealer > box { background-color: $card; background-image: none; color: $fg; border-color: $line; }
                |.view, iconview, treeview.view, textview text, list, row, entry, spinbutton { background-color: $bg; background-image: none; color: $fg; border-color: $line; }
                |headerbar, .titlebar { background: $high; color: $fg; border-color: $line; box-shadow: none; }
                |menu, .menu, .context-menu, popover, popover.background, tooltip, tooltip.background { background-color: $high; background-image: none; color: $fg; border-color: $line; }
                |button { background: $high; color: $fg; border-color: $line; box-shadow: none; text-shadow: none; }
                |button.flat, toolbar button, headerbar button.flat { background: none; border-color: transparent; }
                |button:hover, menuitem:hover, menubar > menuitem:hover, row:hover { background: $line; color: $fg; }
                |button:checked, button:active, .suggested-action { background: $accent; color: #ffffff; }
                |treeview.view header button { background: $card; color: $fg; }
                |scrollbar { background-color: $card; border-color: $line; }
                |scrollbar slider { background-color: $dim; }
                |check:checked, radio:checked, check:indeterminate, switch:checked, progressbar progress, scale highlight, levelbar block.filled { background: $accent; border-color: $accent; color: #ffffff; }
                |notebook > header tab:checked { box-shadow: inset 0 -3px $accent; }
                |*:disabled { color: $dim; }
                |*:selected, *:selected:focus, .view:selected, .view:selected:focus, treeview.view:selected, treeview.view:selected:focus, row:selected, selection, entry selection, textview text selection { background-color: $accent; color: #ffffff; }
                |""".trimMargin()
        }

        /** Von GTK 4 lesen das vor allem Programme mit libadwaita, die ihre Farben als Namen führen. */
        fun gtk4(t: Theme): String {
            val colors = listOf(
                "window_bg_color" to t.surface, "window_fg_color" to t.foreground, "view_bg_color" to t.background, "view_fg_color" to t.foreground,
                "headerbar_bg_color" to t.surfaceHigh, "headerbar_fg_color" to t.foreground, "headerbar_backdrop_color" to t.surface,
                "sidebar_bg_color" to t.surface, "sidebar_fg_color" to t.foreground, "sidebar_backdrop_color" to t.surface,
                "secondary_sidebar_bg_color" to t.surface, "secondary_sidebar_fg_color" to t.foreground,
                "card_bg_color" to t.surfaceHigh, "card_fg_color" to t.foreground, "popover_bg_color" to t.surfaceHigh, "popover_fg_color" to t.foreground,
                "dialog_bg_color" to t.surfaceHigh, "dialog_fg_color" to t.foreground, "accent_bg_color" to t.accentDeep, "accent_fg_color" to 0xffffff,
                "accent_color" to t.accent, "destructive_bg_color" to t.alert, "destructive_color" to t.alert,
            )
            return colors.joinToString("") { (n, c) -> "@define-color $n ${hex(c)};\n" } +
                // Neuere Fassungen führen sie als Variablen
                ":root {\n" + colors.joinToString("") { (n, c) -> "  --${n.replace('_', '-')}: ${hex(c)};\n" } + "}\n"
        }
    }
}
