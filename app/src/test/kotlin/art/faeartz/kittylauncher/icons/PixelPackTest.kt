package art.faeartz.kittylauncher.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelPackTest {
    private fun rows(n: Int, c: Char = '#') = (c.toString().repeat(n) + "\n").repeat(n)
    private val top = "name: Test\nauthor: me\nstyle: cat\ncolor: a ff0000\n\n"
    private fun fails(text: String) = assertThrows(IllegalArgumentException::class.java) { PixelPack.parse(text) }.message!!

    @Test fun `liest Kopf, Symbole und Apps`() {
        val p = PixelPack.parse(top + "[camera] org.a org.b.cam\n" + rows(12) + "\n// Kommentar\n[star]\n" + rows(16, 'a'))
        assertEquals("Test", p.name); assertEquals(PixelStyle.CAT, p.style); assertEquals(2, p.size)
        assertNotNull(p.find(null, "camera")!!.glyph)
        val star = p.find(null, "star")!!
        assertNull(star.glyph); assertEquals(16, star.picture.size); assertEquals(0xffff0000.toInt(), star.picture[3, 3])
    }

    @Test fun `die App geht vor dem Symbol`() {
        val p = PixelPack.parse(top + "[mine] org.a\n" + rows(8, 'a') + "[camera]\n" + rows(12))
        assertEquals(8, p.find("org.a", "camera")!!.picture.size)
        assertEquals(12, p.find("org.x", "camera")!!.picture.size)
        assertNull(p.find("org.x", "phone")); assertNull(p.find(null, null))
    }

    @Test fun `Windows-Zeilenenden stoeren nicht`() = assertEquals(1, PixelPack.parse((top + "[a]\n" + rows(12)).replace("\n", "\r\n")).size)

    @Test fun `Fehler nennen Zeile und Grund`() {
        assertTrue(fails(top + "[a]\n" + rows(7)).startsWith("line 6: a has 7 rows"))
        assertTrue(fails(top + "[a]\n" + rows(12).replaceFirst("#", "##")).startsWith("line 7: a is 12 rows high"))
        assertTrue(fails(top + "[a]\n" + rows(12, 'z')).contains("color z is not set"))
        assertTrue(fails(top + "[a]\n" + rows(12) + "[a]\n" + rows(12)).contains("twice"))
        assertTrue(fails(top + "[../x]\n" + rows(12)).contains("don't know"))
        assertTrue(fails("[a]\n" + rows(12)).contains("name: line"))
        assertTrue(fails(top).contains("no icons"))
        assertTrue(fails("name: x\nstyle: neon\n[a]\n" + rows(12)).contains("style"))
        assertTrue(fails("x".repeat(PixelPack.MAX_BYTES + 1)).contains("bigger"))
    }

    @Test fun `der Katalog laesst nur Passendes durch`() {
        val sha = "a".repeat(64)
        fun e(id: String, path: String = "icons/$id/icons.txt", bytes: Int = 9, hash: String = sha) = """{"id":"$id","path":"$path","bytes":$bytes,"sha256":"$hash"}"""
        val all = listOf(e("gut"), e("gut"), e("../x"), e("b", path = "icons/c/icons.txt"), e("c", bytes = 9_999_999), e("d", hash = "kurz"))
        assertEquals(listOf("gut"), IconCatalog.parse("""{"format":1,"packs":[${all.joinToString(",")}]}""").map { it.id })
        assertThrows(IllegalArgumentException::class.java) { IconCatalog.parse("""{"format":2}""") }
    }

    @Test fun `aus Namen werden Ordner`() {
        assertEquals("my-cute-icons", IconCatalog.idOf(" My cute *Icons*! ")); assertNull(IconCatalog.idOf("ねこ"))
    }
}
