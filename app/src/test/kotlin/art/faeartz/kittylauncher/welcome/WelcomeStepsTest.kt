package art.faeartz.kittylauncher.welcome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeStepsTest {
    @Test fun reihenfolge() {
        assertEquals(
            listOf("hello", "default launcher", "look", "agent", "permissions", "linux"),
            WelcomeStep.entries.map { it.title },
        )
        assertNull(WelcomeStep.Hello.previous)
        assertEquals(WelcomeStep.Launcher, WelcomeStep.Hello.next)
        assertTrue(WelcomeStep.Linux.isLast)
        assertNull(WelcomeStep.Linux.next)
    }

    @Test fun weiterNachNeustart() {
        assertEquals(WelcomeStep.Launcher, WelcomeStep.byName("Launcher"))
        assertEquals(WelcomeStep.Hello, WelcomeStep.byName(null))
        assertEquals(WelcomeStep.Hello, WelcomeStep.byName("gibts nicht"))
    }
}
