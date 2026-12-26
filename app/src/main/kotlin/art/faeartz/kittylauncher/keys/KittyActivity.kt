package art.faeartz.kittylauncher.keys

import android.content.Intent
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.activity.ComponentActivity
import art.faeartz.kittylauncher.HomeActivity
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.apps.SettingsActivity
import art.faeartz.kittylauncher.files.FilesActivity
import art.faeartz.kittylauncher.terminal.TerminalActivity

/** Gemeinsam für alle Fenster: Kürzel mit der Super-Taste und Gamepad-Bedienung. */
abstract class KittyActivity : ComponentActivity() {
    /** Terminal und Linux-Fenster bekommen Gamepad-Tasten und Alt unverändert. */
    protected open val isHome get() = false
    protected open val navigatesByGamepad get() = true

    /** Loslassen einer verbrauchten Taste gehört auch uns, selbst wenn Super schon oben ist. */
    private val held = mutableSetOf<Int>()

    // Öffentliche Methode von Activity, androidx hat sie nur versehentlich als intern markiert
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP && held.remove(code)) return true
        if (event.action == KeyEvent.ACTION_DOWN && (application as KittyApp).prefs.shortcuts) {
            val rightAlt = event.metaState and KeyEvent.META_ALT_RIGHT_ON != 0
            Shortcuts.of(code, event.isMetaPressed, event.isAltPressed && !rightAlt, event.isCtrlPressed, isHome)?.let {
                held += code
                if (event.repeatCount == 0) onShortcut(it)
                return true
            }
        }
        if (navigatesByGamepad) Shortcuts.gamepadNavigation(code)?.let { to ->
            return super.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, to, event.repeatCount, 0, event.deviceId, 0, event.flags, event.source))
        }
        return super.dispatchKeyEvent(event)
    }

    /** Außerhalb des Startbildschirms: Fenster öffnen oder den Startbildschirm damit holen. */
    protected open fun onShortcut(s: Shortcut) {
        when (s.action) {
            ShortcutAction.Terminal -> startActivity(TerminalActivity.intent(this))
            ShortcutAction.Files -> startActivity(Intent(this, FilesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ShortcutAction.Settings -> startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ShortcutAction.NextTheme -> (application as KittyApp).themes.next()
            null -> {}
            else -> startActivity(Intent(this, HomeActivity::class.java).putExtra(SHORTCUT, s.action.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    /** Androids eigene Übersicht (Super + /) zeigt unsere Kürzel mit. */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += KeyboardShortcutGroup("kittylauncher", ShortcutAction.entries.filter { isHome || it.everywhere }.map {
            KeyboardShortcutInfo(it.label, it.key[0].lowercaseChar(), KeyEvent.META_META_ON)
        })
    }

    companion object { const val SHORTCUT = "shortcut" }
}
