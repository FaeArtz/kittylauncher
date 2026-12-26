package art.faeartz.kittylauncher.cats

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SharedTest {
    private val lil = Cat("l", "Lillith", CatLook.PRESETS[0])
    private val mia = Cat("m", "Mia", CatLook.PRESETS[2])
    private val base = Shared.stamp(CatsState(), CatsState(listOf(lil, mia)), 100)
    private fun CatsState.change(at: Long, f: (CatsState) -> CatsState) = Shared.stamp(this, f(this), at)
    /** Beide gleichen über dieselbe Datei ab, bis sich nichts mehr ändert. */
    private fun both(a: CatsState, b: CatsState): Pair<CatsState, CatsState> {
        val file = Shared.decode(Shared.encode(Shared.merge(Shared.items(a), Shared.items(b), 1000)))
        val x = Shared.apply(a, file); val y = Shared.apply(b, file)
        assertEquals(file, Shared.merge(Shared.items(x), file, 1000))
        assertEquals(file, Shared.merge(Shared.items(y), file, 1000))
        return x to y
    }
    private fun fed(id: String, cat: String, at: Long, by: String) = Entry(id, Care.FOOD, cat, at, null, by)

    @Test fun gleichzeitigFuetternUndMalen() {
        val a = base.change(200) { it.edit("m") { c -> c.copy(look = c.look.copy(fur = 5, paint = mapOf(Pose.SLEEP to mapOf(3 to -1)))) } }
        val b = base.change(210) { it.copy(entries = listOf(fed("e1", "m", 205, "ashley"))) }.change(220) { it.edit("m") { c -> c.copy(food = Plan(Mode.HOURS, 5)) } }
        val (x, y) = both(a, b)
        assertEquals(x.cats, y.cats); assertEquals(x.entries, y.entries)
        assertEquals(5, x.cats[1].look.fur); assertEquals(5, x.cats[1].food.hours)
        assertEquals("ashley", x.last(Care.FOOD, "m")?.by)
    }

    @Test fun geloeschtesBleibtWeg() {
        val with = base.change(200) { it.copy(entries = listOf(fed("e1", "m", 200, "finn"))) }
        val (a, b) = both(with, base)
        val (x, y) = both(a.change(300) { it.copy(entries = emptyList()) }, b)
        assertTrue(x.entries.isEmpty() && y.entries.isEmpty())
        val (p, q) = both(x.change(400) { it.without("l") }, y.change(390) { it.edit("l") { c -> c.copy(name = "Lilli") } })
        assertEquals(listOf("m"), p.cats.map { it.id }); assertEquals(p.cats, q.cats)
    }

    @Test fun neuereAngabeGewinntAuchBeiGleichstandGleich() {
        val a = base.change(300) { it.edit("l") { c -> c.copy(name = "A") } }
        val b = base.change(300) { it.edit("l") { c -> c.copy(name = "B") } }
        assertEquals(both(a, b).first.cats, both(b, a).first.cats)
        assertEquals("A", both(a.change(301) { it.edit("l") { c -> c.copy(name = "A") }.copy(litter = Plan(Mode.HOURS)) }.let { s -> s.change(302) { it.edit("l") { c -> c.copy(name = "A2") } }.change(303) { it.edit("l") { c -> c.copy(name = "A") } } }, b).second.cats[0].name)
    }

    @Test fun geraeteEinstellungenBleiben() {
        val a = base.copy(remind = true, quietFrom = 5, snoozed = mapOf("food:l" to 9L))
        val y = both(a, base).second
        assertFalse(y.remind)
        assertTrue(both(a, base).first.remind)
        assertFalse(Shared.encode(Shared.items(a)).contains("remind"))
    }

    @Test fun beitretenMitGleichenNamen() {
        val mine = Shared.stamp(CatsState(), CatsState(listOf(Cat("x", "mia ", CatLook.PRESETS[4]), Cat("y", "Bella", CatLook.PRESETS[1])), listOf(fed("e9", "x", 50, "b"))), 900)
        val file = Shared.items(base)
        val joined = Shared.apply(Shared.adopt(mine, file), Shared.merge(Shared.items(Shared.adopt(mine, file)), file, 1000))
        assertEquals(setOf("l", "m", "y"), joined.cats.map { it.id }.toSet())
        assertEquals("Mia", joined.cats.first { it.id == "m" }.name)
        assertEquals(CatLook.PRESETS[2], joined.cats.first { it.id == "m" }.look)
        assertEquals("m", joined.entries.single().cat)
    }

    @Test fun fremdeDateiNieUeberschreiben() {
        for (s in listOf("", "{}", "hallo", """{"kittylauncher":"cats","version":99,"items":{}}""")) assertThrows(Exception::class.java) { Shared.decode(s) }
    }

    @Test fun standUeberstehtSpeichern() {
        val s = base.change(200) { it.copy(entries = listOf(fed("e1", "m", 200, "finn"))) }
        assertEquals(s, CatsState.from(org.json.JSONObject(s.json().toString())))
    }

    @Test fun adressen() {
        assertEquals("https://cloud.x.de", Nextcloud.address(" cloud.x.de/ "))
        assertEquals("https://x.de/nc", Nextcloud.address("https://x.de/nc/index.php"))
        for (s in listOf("http://x.de", "", "ftp://x", "a b", "https://u:p@x.de")) assertNull(s, Nextcloud.address(s))
    }

    /** Gegen eine echte Nextcloud: KITTY_NC=http://127.0.0.1:8932, KITTY_NC_USERS=a:pw,b:pw */
    @Test fun echteNextcloud() {
        val server = System.getenv("KITTY_NC"); assumeTrue(server != null)
        val (a, b) = System.getenv("KITTY_NC_USERS")!!.split(',').map { it.split(':') }.map { (u, p) ->
            val (id, _) = Nextcloud.user(Nextcloud.Companion.Account(server!!, u, p)); Nextcloud(server, u, p, id) }
        val f = "kätzchen test ${System.nanoTime()}.json"
        assertNull(a.read(f))
        assertTrue(a.write(f, "eins", null))
        assertFalse("gibt es schon", a.write(f, "zwei", null))
        a.share(f, System.getenv("KITTY_NC_USERS")!!.split(',')[1].substringBefore(':'))
        val old = b.read(f)!!
        assertEquals("eins", old.text)
        assertTrue(b.write(f, "von b", old.etag))
        assertFalse("alte fassung", a.write(f, "von a", old.etag))
        assertEquals("von b", a.read(f)!!.text)
        assertTrue(a.write(f, "von a", a.read(f)!!.etag))
        assertEquals("von a", b.read(f)!!.text)
        assertThrows(Nextcloud.Http::class.java) { a.write("gibtsnicht/x.json", "x", null) }
        assertThrows(Nextcloud.Http::class.java) { a.share(f, "niemand-hier") }
        val l = Nextcloud.startLogin(server!!)
        assertNull(Nextcloud.poll(l)); assertTrue(l.url.startsWith("http"))
        assertThrows(Nextcloud.Http::class.java) { Nextcloud(server, "finn", "falsch", "finn").read(f) }
    }
}
