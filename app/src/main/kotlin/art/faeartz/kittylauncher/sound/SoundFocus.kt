package art.faeartz.kittylauncher.sound

/**
 * Wem der Ton des Handys gehört. Programme in Linux wissen davon nichts: sie laufen weiter, wenn jemand anderes
 * dran ist, nur still. Reine Logik, Android steckt in [Phone].
 */
class SoundFocus(private val phone: Phone) {
    enum class Answer { YES, LATER, NO }

    interface Phone {
        fun ask(): Answer
        fun giveBack()
        fun silence(on: Boolean)
        /** Linux ist still, bis der Mensch es will: das soll man sehen und ändern können. */
        fun showMuted(on: Boolean)
    }

    private var audible = false
    private var muted = false

    /** Linux spielt etwas Hörbares oder hat aufgehört. */
    fun audible(on: Boolean) {
        if (on == audible) return
        audible = on
        if (on) ask() else { phone.giveBack(); mute(on = false, forGood = false) }
    }

    /** Anruf, Navigation: der Ton kommt von selbst zurück. */
    fun lostForNow() { if (audible) mute(on = true, forGood = false) }
    /** Andere Musik läuft, oder der Kopfhörer ist weg und es würde sonst laut. */
    fun lost() { if (audible) mute(on = true, forGood = true) }
    fun gained() = mute(on = false, forGood = false)
    /** Der Mensch will Linux wieder hören (Knopf, oder er kommt in ein Linux-Fenster zurück). */
    fun resume() { if (audible && muted) ask() }

    private fun ask() = when (phone.ask()) {
        Answer.YES -> mute(on = false, forGood = false)
        Answer.LATER -> mute(on = true, forGood = false)
        Answer.NO -> mute(on = true, forGood = true)
    }

    private fun mute(on: Boolean, forGood: Boolean) {
        phone.silence(on)
        if (forGood != muted) { muted = forGood; phone.showMuted(forGood) }
    }
}
