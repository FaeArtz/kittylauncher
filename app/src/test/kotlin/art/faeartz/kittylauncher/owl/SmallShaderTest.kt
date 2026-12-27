package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Test

class SmallShaderTest {
    @Test fun bildschirmpunkteJePixel() {
        assertEquals(1, SmallShader.scale(900f, 0f))
        assertEquals(1, SmallShader.scale(100f, 118f))
        assertEquals(4, SmallShader.scale(436f, 118f))
        assertEquals(16, SmallShader.scale(90000f, 10f))
    }
}
