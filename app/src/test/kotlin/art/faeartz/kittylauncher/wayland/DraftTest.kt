package art.faeartz.kittylauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftTest {
    private var screen = ""
    private val draft = Draft({ n -> repeat(n) { screen = String(screen.codePoints().toArray().let { it.copyOf(it.size - 1) }, 0, screen.codePointCount(0, screen.length) - 1) } }, { screen += it })

    @Test fun vorschlagErsetztDenEntwurf() {
        "vtop".indices.forEach { draft.compose("vtop".take(it + 1)) }
        draft.replace(0, 4, "btop ")
        assertEquals("btop ", screen)
    }

    @Test fun vorschlagErsetztEinFertigesWort() {
        draft.commit("echo ")
        draft.commit("vtop")
        draft.replace(5, 9, "btop")
        assertEquals("echo btop", screen)
    }

    @Test fun wiederAufgegriffenesWort() {
        draft.commit("hsllo")
        draft.region(0, 5)
        draft.compose("hallo")
        assertEquals("hallo", screen)
    }

    @Test fun nachEnterIstDasWortWeg() {
        draft.commit("vtop")
        draft.reset()
        screen = ""
        draft.replace(0, 4, "btop")
        assertEquals("", screen)
        draft.commit("a\nb")
        draft.replace(0, 3, "c")
        assertEquals("a\nb", screen)
    }

    @Test fun emojiIstEinRueckschritt() {
        draft.commit("a😺")
        draft.delete(2)
        assertEquals("a", screen)
        draft.delete(1)
        assertEquals("", screen)
    }
}
