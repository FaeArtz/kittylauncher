package art.faeartz.kittylauncher.backup

import art.faeartz.kittylauncher.owl.Placement
import art.faeartz.kittylauncher.owl.RightKinds
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupTest {
    private fun tile(id: String, col: Int = 0, row: Int = 0, w: Int = 2, h: Int = 2, page: Int = 1, widget: String = "asset:notes.owl") = Placement(id, widget, page, col, row, w, h)
    private fun tiles(vararg p: Placement) = JSONArray(p.map { it.json() }).toString()
    private fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> e.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
    private fun read(b: ByteArray, own: Boolean = false) = Backup.read(ByteArrayInputStream(b), own)
    private fun fails(b: ByteArray) = assertThrows(IllegalStateException::class.java) { read(b) }.message!!

    @Test fun `hin und zurueck bleibt alles gleich`() {
        val prefs = mapOf(
            "kitty" to Fields.clean("kitty", mapOf("icons" to false, "theme" to "finn-term", "termFont" to 15.5f, "groups" to setOf("a=GAMES", "b=OTHER"), "favorites" to "x\ny")),
            "owl" to Fields.clean("owl", mapOf("placements" to tiles(tile("n")), "values:n" to """{"note":"käse 🐈"}""", "revoked:store:dice" to setOf("net"))),
            "updates" to Fields.clean("updates", mapOf("auto" to false)))
        val picture = ByteArray(5000) { (it * 7).toByte() }
        val b = Backup(5, "0.1", prefs, mapOf("cats.json" to """{"cats":[]}""".toByteArray(), "background.jpg" to picture, "widgets/store/dice.owl" to "widget".toByteArray()))
        val out = ByteArrayOutputStream().also { b.write(it) }.toByteArray()
        val r = read(out)
        assertEquals(prefs, r.prefs); assertEquals(b.files.keys, r.files.keys); assertArrayEquals(picture, r.files["background.jpg"])
        assertEquals(listOf(tile("n")), r.placements); assertEquals(mapOf("store:dice" to "widget"), r.widgets); assertEquals(5L, r.created)
    }

    @Test fun `passwoerter und erlaubnisse kommen nie hinein`() {
        val all = mapOf("placements" to tiles(tile("n")), "secret:n" to "abc", "storeUrl" to "https://x/", "termux:store:a" to true)
        assertEquals(setOf("placements"), Fields.clean("owl", all).keys)
        assertEquals(setOf("placements", "secret:n"), Fields.clean("owl", all, own = true).keys)
        assertTrue(Fields.clean("kitty", mapOf("gpu" to true, "welcomed" to true, "agentBackend" to "termux")).isEmpty())
        assertEquals(setOf("kitty", "owl", "updates"), Fields.FILES)
    }

    @Test fun `falsche typen fallen heraus statt beim start abzustuerzen`() {
        assertEquals(mapOf("theme" to "x"), Fields.clean("kitty", mapOf("icons" to "ja", "theme" to "x", "look" to 3, "termFont" to 900, "groups" to "a", "pet" to JSONObject.NULL)))
        assertEquals(mapOf("placements" to "[]"), Fields.clean("owl", mapOf("placements" to "kaputt", "values:n" to "{}")))
        val c = Fields.clean("owl", mapOf("placements" to tiles(tile("n"), tile("m", col = 2)), "values:n" to "kein json", "values:m" to "{}"))
        assertEquals(setOf("placements", "values:m"), c.keys)
    }

    @Test fun `kacheln ausserhalb, doppelt oder uebereinander fallen heraus`() {
        val good = tile("a")
        assertEquals(listOf(good), Fields.placements(tiles(good, tile("a", row = 5), tile("b", col = 1), tile("c", col = 3, row = 5), tile("d", row = -1), tile("e", w = 0, row = 5), tile("f", page = 5000))))
    }

    @Test fun `fremde pfade werden nie geschrieben`() {
        for (p in listOf("../x.owl", "widgets/../../a.owl", "widgets/store/../a.owl", "/etc/passwd", "arch/root/.bashrc", "widgets/a/b.owl", "widgets/.owl", "widgets/store/A.owl", "shared_prefs/purr.xml")) assertEquals(p, 0, Backup.limit(p))
        assertTrue(read(zip("backup.json" to """{"format":1}""", "../x.owl" to "a", "neu/datei" to "b")).files.isEmpty())
    }

    @Test fun `kaputte dateien sagen, was los ist`() {
        assertEquals("this is not a kittylauncher backup", fails("hallo".toByteArray()))
        assertEquals("this is not a kittylauncher backup", fails(zip("a.txt" to "b")))
        assertEquals("this is not a kittylauncher backup", fails(zip("backup.json" to "{}")))
        assertEquals("this backup is damaged", fails(zip("backup.json" to "nein")))
        assertTrue("newer" in fails(zip("backup.json" to """{"format":2}""")))
        assertTrue("cats" in fails(zip("backup.json" to """{"format":1}""", "cats.json" to """{"cats":[1]}""")))
        assertTrue("too big" in fails(zip("backup.json" to """{"format":1}""", "widgets/a.owl" to "x".repeat(300_000))))
        val b = Backup(0, "", emptyMap(), mapOf("cats.json" to """{"cats":[]}""".toByteArray(), "background.jpg" to ByteArray(3000) { (it * it).toByte() }, "widgets/a.owl" to "A".toByteArray()))
        val whole = ByteArrayOutputStream().also { b.write(it) }.toByteArray()
        for (n in whole.indices) runCatching { read(whole.copyOf(n)) }.fold({ assertEquals("$n", b.files.keys, it.files.keys) }, { assertTrue("$n: $it", it is IllegalStateException) })
        assertTrue(runCatching { read(whole.copyOf(whole.size / 2)) }.isFailure)
    }

    @Test fun `neue widgets duerfen erst einmal nichts`() {
        val b = Backup(0, "", mapOf("owl" to mapOf("revoked:file:a.owl" to setOf("net"))), mapOf("widgets/a.owl" to "A".toByteArray(), "widgets/store/s.owl" to "S".toByteArray()))
        val all = RightKinds.ALL.toSet()
        assertEquals(mapOf("file:a.owl" to all, "store:s" to all), Fields.revoked(b, false, { null }) { emptySet() })
        assertEquals(mapOf("file:a.owl" to setOf("net"), "store:s" to emptySet<String>()), Fields.revoked(b, true, { null }) { emptySet() })
        // Unverändert schon hier: was hier entzogen ist, bleibt entzogen. Gleicher Name, anderer Text: neu.
        assertEquals(mapOf("file:a.owl" to setOf("net", "shell"), "store:s" to all), Fields.revoked(b, false, { if (it == "file:a.owl") "A" else "anders" }) { setOf("shell") })
        assertEquals(all, b.withRevoked(Fields.revoked(b, false, { null }) { emptySet() }).prefs["owl"]!!["revoked:store:s"])
    }

    /** Vergisst jemand eine neue Einstellung in [Fields], fällt es hier auf. */
    @Test fun `aussehen und startseite sind dabei`() {
        val all = mapOf("ownTheme" to "1,2,3,4", "deepBlack" to true, "corners" to "round", "tileOpacity" to "60", "clock12" to true, "clockSeconds" to true,
            "columns" to "5", "favoriteNames" to false, "swipeDown" to false, "hidden" to setOf("a:x/y"))
        assertEquals(all, Fields.clean("kitty", all))
    }

    @Test fun `icon packs kommen mit, andere dateien daneben nicht`() {
        for (ok in listOf("icons/candy.txt", "icons/own_my-icons.txt")) assertTrue(ok, Backup.limit(ok) > 0)
        for (no in listOf("icons/../kitty.txt", "icons/a/b.txt", "icons/candy.part", "icons/own_.txt", "icons.txt")) assertEquals(no, 0, Backup.limit(no))
    }
}
