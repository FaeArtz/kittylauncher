package art.faeartz.kittylauncher.ui

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import android.text.InputType

/** Welches Textfeld wir der Bildschirmtastatur vorspielen, wenn jede Taste roh nach Linux gehen soll. */
object KeyboardType {
    /**
     * Ohne Vorschläge, aber kein Passwortfeld: sonst sperren Tastaturen (z. B. Samsung) die Emoji. SwiftKey hält sich
     * nicht an NO_SUGGESTIONS und macht aus "t.sh" "t. sh"; nur dort also doch das (sichtbare) Passwortfeld.
     */
    fun raw(context: Context): Int = raw(Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD), hardware(context))

    /**
     * [hardware]: Was von einer echten Tastatur kommt, "korrigiert" Gboard trotz NO_SUGGESTIONS (aus urllib wird urolog).
     * Im Passwortfeld nicht, und die Emoji der Bildschirmtastatur fehlen dann niemandem.
     */
    fun raw(keyboard: String?, hardware: Boolean = false): Int {
        val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        return if (hardware || keyboard.orEmpty().startsWith("com.touchtype.swiftkey")) plain or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else plain
    }

    private fun hardware(context: Context): Boolean = context.resources.configuration.let {
        it.keyboard == Configuration.KEYBOARD_QWERTY && it.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES
    }
}
