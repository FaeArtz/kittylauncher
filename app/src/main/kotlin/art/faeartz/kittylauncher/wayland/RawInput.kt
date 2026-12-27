package art.faeartz.kittylauncher.wayland

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.TextAttribute
import androidx.annotation.RequiresApi
import kotlin.math.abs

/**
 * Was die Bildschirmtastatur seit der letzten echten Taste getippt hat. Nur daran darf sie nachträglich etwas ändern
 * (Wortvorschlag, Autokorrektur); was davor steht, gehört dem Programm.
 */
class Draft(private val back: (Int) -> Unit, private val type: (String) -> Unit) {
    /** Getippter Text, der Entwurf steht an seinem Ende. */
    private var tail = ""
    private var composing = ""

    fun compose(text: String) {
        val step = Composing.diff(composing, text)
        if (step.backspaces > 0) back(step.backspaces)
        if (step.insert.isNotEmpty()) type(step.insert)
        tail = (tail.dropLast(composing.length) + text).substringAfterLast('\n').takeLast(MAX)
        composing = text
    }

    fun commit(text: String) { compose(text); finish() }

    fun finish() { composing = "" }

    /** Die Tastatur greift ein fertiges Wort wieder auf. false: das ist nicht mehr unser Text. */
    fun region(start: Int, end: Int): Boolean {
        finish()
        val n = abs(end - start)
        if (n > tail.length) return false
        composing = tail.takeLast(n)
        return true
    }

    /** Wortvorschlag angetippt (Android 14+): der Entwurf oder das Wort davor wird ersetzt. */
    fun replace(start: Int, end: Int, text: String) {
        // Steht das Wort nicht mehr da, lieber nichts tun als es anzuhängen
        if (composing.isEmpty() && !region(start, end)) return
        commit(text)
    }

    /** [units] in UTF-16-Einheiten, wie Android zählt; ein Emoji ist trotzdem nur ein Rückschritt. */
    fun delete(units: Int) {
        finish()
        val n = units.coerceAtLeast(1)
        val gone = tail.takeLast(n)
        back(gone.codePointCount(0, gone.length) + (n - gone.length))
        tail = tail.dropLast(n)
    }

    /** Eine echte Taste (Enter, Pfeile): ab hier fängt neuer Text an. */
    fun reset() { tail = ""; composing = "" }

    private companion object { const val MAX = 256 }
}

/** Verbindung zur Bildschirmtastatur für Terminal und Linux-Fenster: beide kennen nur Tasten, kein Textfeld. */
class RawInput(view: View, private val draft: Draft, private val key: (KeyEvent) -> Unit) : BaseInputConnection(view, false) {
    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean { draft.commit(text.toString()); return true }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean { draft.compose(text.toString()); return true }

    override fun finishComposingText(): Boolean { draft.finish(); return true }

    override fun setComposingRegion(start: Int, end: Int): Boolean { draft.region(start, end); return true }

    /** Gboard ersetzt so ein Wort durch einen Vorschlag. Ohne das landet es in einem Puffer, den niemand liest. */
    @RequiresApi(34)
    override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean {
        draft.replace(start, end, text.toString())
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean { draft.delete(beforeLength); return true }

    override fun sendKeyEvent(event: KeyEvent): Boolean { draft.reset(); key(event); return true }

    companion object {
        /**
         * [private]: die Tastatur soll nichts aus Linux in ihr Wörterbuch aufnehmen. Gboard sperrt dann auch sein Mikrofon,
         * darum nur auf Wunsch.
         */
        fun options(private: Boolean): Int = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            if (private) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0

        fun options(context: android.content.Context): Int =
            options((context.applicationContext as? art.faeartz.kittylauncher.KittyApp)?.prefs?.privateKeyboard == true)
    }
}
