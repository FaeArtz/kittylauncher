package art.faeartz.kittylauncher.owl

import android.app.ApplicationExitInfo as Exit
import org.junit.Assert.assertEquals
import org.junit.Test

class ShaderGuardTest {
    @Test fun `nur wirkliche abstuerze sprechen gegen einen shader`() {
        for (r in listOf(Exit.REASON_CRASH, Exit.REASON_CRASH_NATIVE, Exit.REASON_ANR, null)) assertEquals("$r", false, ShaderGuard.harmless(r, 500))
        for (r in listOf(Exit.REASON_USER_REQUESTED, Exit.REASON_SIGNALED, Exit.REASON_LOW_MEMORY)) assertEquals("$r", true, ShaderGuard.harmless(r, 500))
    }

    @Test fun `haengt der launcher und wird dann beendet, zaehlt es`() {
        assertEquals(false, ShaderGuard.harmless(Exit.REASON_USER_REQUESTED, 20_000))
        assertEquals(false, ShaderGuard.harmless(Exit.REASON_USER_REQUESTED, -5))
    }
}
