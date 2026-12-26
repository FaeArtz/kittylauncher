package art.faeartz.kittylauncher.sound

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundFocusTest {
    private val seen = mutableListOf<String>()
    private var answer = SoundFocus.Answer.YES
    private val f = SoundFocus(object : SoundFocus.Phone {
        override fun ask() = answer.also { seen += "ask" }
        override fun giveBack() { seen += "back" }
        override fun silence(on: Boolean) { seen += if (on) "quiet" else "loud" }
        override fun showMuted(on: Boolean) { seen += if (on) "shown" else "hidden" }
    })
    private fun after(what: () -> Unit): List<String> { seen.clear(); what(); return seen.toList() }

    @Test fun `spielen fragt, aufhören gibt zurück`() {
        assertEquals(listOf("ask", "loud"), after { f.audible(true) })
        assertEquals(emptyList<String>(), after { f.audible(true) })
        assertEquals(listOf("back", "loud"), after { f.audible(false) })
    }

    @Test fun `nach einem Anruf kommt der Ton von selbst wieder`() {
        f.audible(true)
        assertEquals(listOf("quiet"), after { f.lostForNow() })
        assertEquals(emptyList<String>(), after { f.resume() })
        assertEquals(listOf("loud"), after { f.gained() })
    }

    @Test fun `andere Musik macht still, bis jemand Linux wieder hören will`() {
        f.audible(true)
        assertEquals(listOf("quiet", "shown"), after { f.lost() })
        assertEquals(listOf("ask", "loud", "hidden"), after { f.resume() })
        f.lost()
        // Pause und wieder an im Programm zählt auch
        assertEquals(listOf("back", "loud", "hidden", "ask", "loud"), after { f.audible(false); f.audible(true) })
    }

    @Test fun `während eines Anrufs bleibt es still`() {
        answer = SoundFocus.Answer.LATER
        assertEquals(listOf("ask", "quiet"), after { f.audible(true) })
        assertEquals(listOf("loud"), after { f.gained() })
        answer = SoundFocus.Answer.NO
        f.audible(false)
        assertEquals(listOf("ask", "quiet", "shown"), after { f.audible(true) })
    }

    @Test fun `ohne Ton aus Linux passiert nichts`() {
        assertEquals(emptyList<String>(), after { f.lost(); f.lostForNow(); f.resume() })
    }
}
