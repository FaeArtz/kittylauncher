package art.faeartz.kittylauncher.wayland

import art.faeartz.kittylauncher.wayland.Composing.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposingTest {
    @Test fun wachsenderEntwurf() {
        assertEquals(Step(0, "h"), Composing.diff("", "h"))
        assertEquals(Step(0, "a"), Composing.diff("h", "ha"))
        assertEquals(Step(0, "llo"), Composing.diff("ha", "hallo"))
    }

    @Test fun tastaturSchreibtUm() {
        // Autokorrektur: "hsllo" → "hallo"
        assertEquals(Step(4, "allo"), Composing.diff("hsllo", "hallo"))
        assertEquals(Step(2, ""), Composing.diff("hal", "h"))
    }

    @Test fun emojiIstEinZeichen() {
        assertEquals(Step(1, "💜"), Composing.diff("😺", "💜"))
        assertEquals(Step(0, "😺"), Composing.diff("", "😺"))
    }

    /** Was Linux am Ende sieht, wenn man alle Schritte nacheinander anwendet. */
    @Test fun ergebnisStimmt() {
        var screen = ""
        var composing = ""
        for (s in listOf("w", "wi", "wie", "wue", "wie", "wie 😺")) {
            val step = Composing.diff(composing, s)
            val cps = screen.codePoints().toArray()
            screen = String(cps, 0, cps.size - step.backspaces) + step.insert
            composing = s
        }
        assertEquals("wie 😺", screen)
    }
}
