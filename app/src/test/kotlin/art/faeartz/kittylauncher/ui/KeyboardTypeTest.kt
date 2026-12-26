package art.faeartz.kittylauncher.ui

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardTypeTest {
    private fun password(ime: String?) = KeyboardType.raw(ime) and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

    @Test fun nurSwiftKeyBekommtEinPasswortfeld() {
        assertEquals(true, password("com.touchtype.swiftkey/com.touchtype.KeyboardService"))
        assertEquals(true, password("com.touchtype.swiftkey.beta/com.touchtype.KeyboardService"))
        assertEquals(false, password("com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"))
        assertEquals(false, password("com.samsung.android.honeyboard/.service.HoneyBoardService"))
        assertEquals(false, password(null))
    }

    @Test fun echteTastaturBekommtKeineAutokorrektur() {
        val t = KeyboardType.raw("com.google.android.inputmethod.latin/x", hardware = true)
        org.junit.Assert.assertEquals(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, t and InputType.TYPE_MASK_VARIATION)
    }
}
