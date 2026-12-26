package art.faeartz.kittylauncher.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullDownTest {
    private fun pull(closed: Boolean, vararg rest: Float) = PullDown(100f).run { start(closed); rest.forEach(::move); end() }

    @Test fun `weit genug nach unten`() { assertTrue(pull(true, 60f, 60f)); assertFalse(pull(true, 60f)) }
    @Test fun `nicht beim schliessen der app-liste`() = assertFalse(pull(false, 200f))
    @Test fun `zittern stoert nicht, hochwischen schon`() { assertTrue(pull(true, 90f, -3f, 40f)); assertFalse(pull(true, -150f, 200f)) }
    @Test fun `ein zug gilt nur einmal`() { val p = PullDown(10f); p.start(true); p.move(20f); assertTrue(p.end()); assertFalse(p.end()) }
}
