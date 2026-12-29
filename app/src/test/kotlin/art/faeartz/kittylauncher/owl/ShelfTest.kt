package art.faeartz.kittylauncher.owl

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShelfTest {
    private fun store(id: String, about: String = "", category: String = "", sha: String = "neu") =
        StoreEntry(id, id, about, "1.0", "MIT", "", 4, 2, "widgets/$id/widget.owl", 1, sha, JSONObject(), category = category)
    private fun local(id: String, title: String, src: String = "", bundled: Boolean = false, fromStore: Boolean = false) = CatalogEntry(id, title, src, bundled, fromStore)

    private val items = Shelf.of(
        listOf(local("asset:uhr.owl", "clock", "widget \"clock\" {\n  size: 2x2\n  meta { description: \"The time\" }", bundled = true),
            local("file:x.owl", "mine"), local("store:dice", "dice", fromStore = true), local("store:weg", "gone", fromStore = true)),
        listOf(store("dice", "roll", "pen & paper"), store("snake", "swipe to steer", "games"), store("moon", "phase and time", "weather")),
    ) { mapOf("dice" to "alt", "moon" to "neu")[it] }

    @Test fun `installierte stehen nur einmal da`() {
        assertEquals(listOf("clock", "mine", "gone", "dice", "snake", "moon"), items.map { it.name })
        assertEquals(ShelfItem.State.UPDATE, items.first { it.name == "dice" }.state)
        assertEquals(ShelfItem.State.INSTALLED, items.first { it.name == "gone" }.state)
        assertEquals(ShelfItem.State.INSTALLED, items.first { it.name == "moon" }.state)
        assertEquals(items.size, items.map { it.key }.toSet().size)
    }

    @Test fun `filter nur fuer das, was da ist`() {
        assertEquals(listOf("all", "updates", "mine", "time", "games", "pen & paper", "weather"), Shelf.filters(items))
        assertEquals(listOf("all"), Shelf.filters(emptyList()))
        assertEquals(listOf("dice"), Shelf.find(items, "", Shelf.UPDATES).map { it.name })
        assertEquals(listOf("mine", "gone", "dice", "moon"), Shelf.find(items, "", Shelf.MINE).map { it.name })
        assertEquals(listOf("snake"), Shelf.find(items, "", "games").map { it.name })
    }

    @Test fun `suche in name, text und kategorie, name zuerst`() {
        assertEquals(listOf("dice"), Shelf.find(items, "PEN roll", Shelf.ALL).map { it.name })
        assertEquals(listOf("clock", "moon"), Shelf.find(items, "time", Shelf.ALL).map { it.name })
        assertEquals("moon", Shelf.find(items, "mo", Shelf.ALL).first().name)
        assertTrue(Shelf.find(items, "gibtsnicht", Shelf.ALL).isEmpty())
    }

    @Test fun `groesse und beschreibung aus dem quelltext`() {
        assertEquals(4 to 2, Shelf.size("widget \"a\" {\n  size: 4x2\n")); assertEquals(2 to 2, Shelf.size("widget \"a\" {}"))
        assertEquals("The time", items.first().about)
    }

    @Test fun `jedes eingebaute widget hat bild und kategorie`() {
        val dir = File("src/main/assets")
        val names = File(dir, "widgets").list()!!.filter { it.endsWith(".owl") }
        for (n in names) {
            assertTrue(n, File(dir, "previews/${n.removeSuffix(".owl")}.png").isFile)
            assertTrue(n, Shelf.of(listOf(local("asset:$n", n, bundled = true)), emptyList()) { null }.single().category.isNotEmpty())
        }
        for (n in NativeWidget.ALL) {
            assertTrue(n.id, File(dir, "previews/${n.title}.png").isFile)
            val item = Shelf.of(listOf(local(n.id, n.title, bundled = true)), emptyList()) { null }.single()
            assertEquals(listOf(n.w, n.h, n.category, n.about), listOf(item.w, item.h, item.category, item.about))
        }
    }

    @Test fun `kategorie aus dem katalog nur, wenn sie passt`() {
        fun of(c: String) = StoreCatalog.parse("""{"format":1,"widgets":[{"id":"a","path":"widgets/a/widget.owl","sha256":"${"a".repeat(64)}","bytes":9,"category":"$c"}]}""").single().category
        assertEquals("pen & paper", of("pen & paper")); assertEquals("", of("<b>")); assertEquals("", of("x".repeat(40)))
    }

    @Test fun `neu ist, was beim letzten besuch noch nicht da war`() {
        val all = listOf(store("dice"), store("snake"), store("koi"))
        fun fresh(seen: Set<String>?) = Shelf.of(emptyList(), all, seen = seen) { if (it == "koi") "neu" else null }.filter { it.fresh }.map { it.name }
        assertEquals(emptyList<String>(), fresh(null))
        assertEquals(listOf("snake"), fresh(setOf("dice")))
        val items = Shelf.of(emptyList(), all, seen = setOf("dice", "koi")) { null }
        assertEquals(listOf("all", "new"), Shelf.filters(items)); assertEquals(listOf("snake"), Shelf.find(items, "", Shelf.FRESH).map { it.name })
    }

    @Test fun `ohne linux blendet befehle und dateien aus, netz bleibt`() {
        fun r(s: String) = JSONObject(s)
        assertTrue(Shelf.needsLinux(r("""{"commands":["df"]}"""))); assertTrue(Shelf.needsLinux(r("""{"files":["~/x"]}"""))); assertTrue(Shelf.needsLinux(r("""{"actions":["terminal"]}""")))
        assertTrue(!Shelf.needsLinux(r("""{"hosts":["archlinux.org"],"android":["battery"],"actions":["url"]}""")))
        val items = Shelf.of(listOf(local("asset:system.owl", "system", bundled = true), local("asset:uhr.owl", "clock", bundled = true), local(NativeWidget.ALL.first { it.commands.isNotEmpty() }.id, "terminal", bundled = true)),
            emptyList(), linux = setOf("asset:system.owl")) { null }
        assertEquals(listOf("clock"), Shelf.find(items, "", Shelf.ALL, noLinux = true).map { it.name })
        assertEquals(3, Shelf.find(items, "", Shelf.ALL).size)
    }
}
