package art.faeartz.kittylauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NerdSymbolsTest {
    @Test fun nurWasAndroidNichtKennt() {
        for (cp in listOf(0xE0B0, 0xF07B, 0xF303, 0xF0219, 0x23FB)) assertTrue(cp.toString(16), NerdSymbols.isSymbol(cp))
        for (cp in listOf('a'.code, 0x2500, 0x2588, 0x1F44C, 0x2764, 0xFFFD)) assertFalse(cp.toString(16), NerdSymbols.isSymbol(cp))
    }

    @Test fun powerlineFuelltDieZelleIconsNicht() {
        assertTrue(NerdSymbols.fillsCell(0xE0B0))
        assertFalse(NerdSymbols.fillsCell(0xE0A0))
        assertFalse(NerdSymbols.fillsCell(0xF07B))
    }

    @Test fun iconBleibtInSeinemPlatz() {
        assertEquals(10f, NerdSymbols.iconSize(10f, 24f, roomy = false), 0f)
        assertEquals(16f, NerdSymbols.iconSize(10f, 24f, roomy = true), 0f)
        assertEquals(14f, NerdSymbols.iconSize(10f, 14f, roomy = true), 0f)
    }

    @Test fun schriftLiegtBei() = assertTrue(File("src/main/assets/fonts/SymbolsNerdFontMono-Regular.ttf").length() > 1_000_000)
}
