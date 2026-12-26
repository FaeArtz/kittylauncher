package art.faeartz.kittylauncher.ui

import android.content.Context
import android.provider.Settings
import android.text.InputType

/** Welches Textfeld wir der Bildschirmtastatur vorspielen, wenn jede Taste roh nach Linux gehen soll. */
object KeyboardType {
    /**
     * Ohne Vorschläge, aber kein Passwortfeld: sonst sperren Tastaturen (z. B. Samsung) die Emoji. SwiftKey hält sich
     * nicht an NO_SUGGESTIONS und macht aus "t.sh" "t. sh"; nur dort also doch das (sichtbare) Passwortfeld.
     */
    fun raw(context: Context): Int = raw(Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD))

    fun raw(keyboard: String?): Int {
        val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        return if (keyboard.orEmpty().startsWith("com.touchtype.swiftkey")) plain or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else plain
    }
}
