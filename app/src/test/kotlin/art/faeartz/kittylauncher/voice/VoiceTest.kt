package art.faeartz.kittylauncher.voice

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin
import kotlin.random.Random

class VoiceTest {
    private val frame = 480
    private val rnd = Random(7)
    private fun noise(a: Float) = FloatArray(frame) { (rnd.nextFloat() * 2 - 1) * a }
    private fun tone(a: Float) = FloatArray(frame) { a * sin(it * 0.1f) }
    private fun Endpointer.run(ms: Int, f: () -> FloatArray): Endpointer.Verdict {
        repeat(ms / 30) { val v = feed(f()); if (v != Endpointer.Verdict.GoOn) return v }
        return Endpointer.Verdict.GoOn
    }

    @Test fun satzEndetNachDerPause() {
        val e = Endpointer()
        assertEquals(Endpointer.Verdict.GoOn, e.run(500) { noise(0.002f) })
        assertEquals(Endpointer.Verdict.GoOn, e.run(1500) { tone(0.1f) })
        assertEquals("kurze Pause im Satz", Endpointer.Verdict.GoOn, e.run(900) { noise(0.002f) })
        assertEquals(Endpointer.Verdict.GoOn, e.run(900) { tone(0.1f) })
        assertEquals(Endpointer.Verdict.Finished, e.run(2000) { noise(0.002f) })
    }

    @Test fun stilleUndRauschenSindKeineSprache() {
        for (a in listOf(0f, 0.002f, 0.03f)) {
            val e = Endpointer()
            assertEquals("Pegel $a", Endpointer.Verdict.NothingSaid, e.run(20_000) { noise(a) })
            assertFalse(e.spoke)
        }
    }

    @Test fun leisesSprechenUndSofortLossprechen() {
        val e = Endpointer()
        e.run(300) { noise(0.001f) }; e.run(600) { tone(0.012f) }
        assertTrue(e.spoke)
        val f = Endpointer()
        f.run(600) { tone(0.1f) }; f.run(120) { noise(0.002f) }; f.run(600) { tone(0.1f) }
        assertEquals(Endpointer.Verdict.Finished, f.run(3000) { noise(0.002f) })
    }

    @Test fun lauterRaumEndetTrotzdem() {
        val e = Endpointer()
        e.run(600) { noise(0.03f) }; e.run(1500) { tone(0.25f) }
        assertEquals(Endpointer.Verdict.Finished, e.run(3000) { noise(0.03f) })
    }

    @Test fun schnelleBibliothekNurWennAlleKerneKoennen() {
        val new = "Features\t: fp asimd fphp asimdhp asimddp"
        val old = "Features\t: fp asimd evtstrm aes crc32"
        assertTrue(WhisperLib.fast("$new\n$new\n"))
        assertFalse(WhisperLib.fast("$new\n$old\n"))
        assertFalse(WhisperLib.fast(old)); assertFalse(WhisperLib.fast(""))
    }

    @Test fun aufraeumen() {
        assertEquals("Kamera", Voice.clean(" Kamera."))
        assertEquals("wie wird das Wetter morgen?", Voice.clean(" [Musik] wie wird  das Wetter morgen? (lacht)"))
        assertEquals("Das ist ein ganzer Satz.", Voice.clean("Das ist ein ganzer Satz."))
        assertEquals("", Voice.clean(" [BLANK_AUDIO] "))
    }
}
