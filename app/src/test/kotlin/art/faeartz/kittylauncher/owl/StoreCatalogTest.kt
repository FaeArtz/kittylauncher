package art.faeartz.kittylauncher.owl

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreCatalogTest {
    private val data = "widget \"x\" { Text { text: 1 } }".toByteArray()
    private val sha = StoreCatalog.sha256(data)

    private fun entry(id: String, path: String = "widgets/$id/widget.owl", hash: String = sha, bytes: Int = data.size) =
        """{"id":"$id","name":"$id","path":"$path","sha256":"$hash","bytes":$bytes,"size":[4.0,2.0],"version":"1.0",
           "rights":{"commands":[],"hosts":["wttr.in"]}}"""

    @Test fun liestGueltigeEintraege() {
        val list = StoreCatalog.parse("""{"format":1,"widgets":[${entry("wetter")}]}""")
        assertEquals(1, list.size)
        val e = list[0]
        assertEquals("wetter", e.id)
        assertEquals(4, e.w)
        assertEquals(2, e.h)
        assertEquals("widgets/wetter/widget.owl", e.path)
    }

    @Test fun verwirftUnpassendeEintraege() {
        val bad = listOf(
            entry("../etc"),
            entry("Gross"),
            entry("ok", path = "widgets/anderes/widget.owl"),
            entry("ok2", path = "../../x.owl"),
            entry("kurz", hash = "abc"),
            entry("riesig", bytes = 10_000_000),
            entry("leer", bytes = 0),
        )
        val list = StoreCatalog.parse("""{"format":1,"widgets":[${(bad + entry("gut")).joinToString(",")}]}""")
        assertEquals(listOf("gut"), list.map { it.id })
    }

    @Test fun doppelteIdNurEinmal() {
        val list = StoreCatalog.parse("""{"format":1,"widgets":[${entry("a")},${entry("a")}]}""")
        assertEquals(1, list.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unbekanntesFormat() {
        StoreCatalog.parse("""{"format":2,"widgets":[]}""")
    }

    @Test fun pruefsumme() {
        val e = StoreCatalog.parse("""{"format":1,"widgets":[${entry("a")}]}""")[0]
        assertNull(StoreCatalog.verify(e, data))
        val changed = data.copyOf().also { it[3] = 'X'.code.toByte() }
        assertEquals("checksum does not match", StoreCatalog.verify(e, changed))
        assertTrue(StoreCatalog.verify(e, data + 1)!!.startsWith("wrong size"))
    }

    @Test fun rechteGruppen() {
        val r = JSONObject("""{"commands":[],"hosts":["a.org"],"files":[],"android":["battery"],"actions":["terminal","haptic"]}""")
        assertEquals(listOf(RightKinds.SHELL, RightKinds.NET, RightKinds.ANDROID), RightKinds.used(r))
        assertEquals(emptyList<String>(), RightKinds.used(JSONObject("""{"actions":["haptic","copy"]}""")))
        assertEquals(RightKinds.SHELL, RightKinds.ofSource("stream"))
        assertEquals(RightKinds.ANDROID, RightKinds.ofSource("android.battery"))
        assertNull(RightKinds.ofSource("clock"))
    }

    @Test fun neueRechteBeimUpdate() {
        val old = JSONObject("""{"hosts":["wttr.in"],"commands":["uptime"]}""")
        val new = JSONObject("""{"hosts":["wttr.in","evil.example"],"commands":["uptime"],"files":["/etc/passwd"]}""")
        val added = RightKinds.added(old, new)
        assertEquals("""{"hosts":["evil.example"],"files":["/etc/passwd"]}""", added.toString())
        assertEquals(0, RightKinds.added(new, old).length())
    }
}
