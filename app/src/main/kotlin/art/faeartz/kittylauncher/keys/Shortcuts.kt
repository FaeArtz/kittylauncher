package art.faeartz.kittylauncher.keys

import art.faeartz.kittylauncher.ui.tr
import android.view.KeyEvent

/** Was ein Kürzel auslöst. [key] und [button] so, wie sie in der Übersicht stehen. */
enum class ShortcutAction(label: String, val key: String, val button: String?, val everywhere: Boolean = false) {
    Apps("all apps", "D", "Y", everywhere = true),
    Terminal("terminal", "T", "start", everywhere = true),
    Files("files", "F", null, everywhere = true),
    Settings("settings", "S", "select", everywhere = true),
    Bar("search bar", "/", "X"),
    Speak("speak", "V", null, everywhere = true),
    Agent("choose agent", "A", null),
    PageLeft("page to the left", "←", "L1"),
    PageRight("page to the right", "→", "R1"),
    NextTheme("next theme", "N", null, everywhere = true),
    Help("this list", "K", null, everywhere = true);

    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
}

/** Ein ausgelöstes Kürzel; [favorite] 0–5 öffnet einen angepinnten Favoriten, sonst zählt [action]. */
data class Shortcut(val action: ShortcutAction?, val favorite: Int = -1)

/**
 * Tasten → Kürzel, ohne Android-Zustand (testbar). Super gilt überall in kittylauncher, Alt nur auf dem
 * Startbildschirm: Terminal und Linux-Programme brauchen Alt selbst, und Android behält manche
 * Super-Kombinationen für sich.
 */
object Shortcuts {
    private val letters = mapOf(
        KeyEvent.KEYCODE_D to ShortcutAction.Apps, KeyEvent.KEYCODE_T to ShortcutAction.Terminal,
        KeyEvent.KEYCODE_F to ShortcutAction.Files, KeyEvent.KEYCODE_S to ShortcutAction.Settings,
        KeyEvent.KEYCODE_SLASH to ShortcutAction.Bar, KeyEvent.KEYCODE_A to ShortcutAction.Agent,
        KeyEvent.KEYCODE_DPAD_LEFT to ShortcutAction.PageLeft, KeyEvent.KEYCODE_DPAD_RIGHT to ShortcutAction.PageRight,
        KeyEvent.KEYCODE_V to ShortcutAction.Speak, KeyEvent.KEYCODE_N to ShortcutAction.NextTheme, KeyEvent.KEYCODE_K to ShortcutAction.Help,
    )
    private val buttons = mapOf(
        KeyEvent.KEYCODE_BUTTON_Y to ShortcutAction.Apps, KeyEvent.KEYCODE_BUTTON_START to ShortcutAction.Terminal,
        KeyEvent.KEYCODE_BUTTON_SELECT to ShortcutAction.Settings, KeyEvent.KEYCODE_BUTTON_X to ShortcutAction.Bar,
        KeyEvent.KEYCODE_BUTTON_L1 to ShortcutAction.PageLeft, KeyEvent.KEYCODE_BUTTON_R1 to ShortcutAction.PageRight,
    )

    fun of(keyCode: Int, meta: Boolean, alt: Boolean, ctrl: Boolean, home: Boolean): Shortcut? {
        if (home) buttons[keyCode]?.let { return Shortcut(it) }
        // AltGr meldet Alt, auf manchen Tastaturen zusammen mit Strg: das sind Zeichen, keine Kürzel
        if (ctrl || !(meta || (alt && home))) return null
        if (home && keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_6) return Shortcut(null, keyCode - KeyEvent.KEYCODE_1)
        return letters[keyCode]?.takeIf { home || it.everywhere }?.let { Shortcut(it) }
    }

    /** A bestätigt, B geht zurück: so versteht es jede Oberfläche, die ein Steuerkreuz kennt. */
    fun gamepadNavigation(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
        else -> null
    }
}
