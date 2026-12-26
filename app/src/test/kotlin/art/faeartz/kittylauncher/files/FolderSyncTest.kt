package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.files.FolderSync.Meta
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Handy-Seite als normaler Ordner; Änderungszeit wie bei SAF eigene, nicht die der Quelle. */
private class DirRemote(val root: File) : FolderSync.Remote {
    var clock = 5_000_000L
    override fun list(): Map<String, Meta> {
        val out = sortedMapOf<String, Meta>()
        fun walk(d: File, pre: String) {
            for (f in d.listFiles().orEmpty()) {
                val rel = pre + f.name
                if (f.isDirectory) { out[rel] = Meta(true, -1, 0); walk(f, "$rel/") } else out[rel] = Meta(false, f.length(), f.lastModified())
            }
        }
        walk(root, "")
        return out
    }
    override fun read(path: String, dest: File) { File(root, path).copyTo(dest, overwrite = true) }
    override fun write(path: String, src: File): Meta {
        val f = File(root, path); if (!f.parentFile!!.isDirectory) error("ordner fehlt"); src.copyTo(f, overwrite = true); f.setLastModified(clock); clock += 1000
        return Meta(false, f.length(), f.lastModified())
    }
    /** Läuft vor dem Löschen: hier kann ein Test dazwischenfunken wie eine andere App. */
    var beforeStat: () -> Unit = {}
    override fun stat(path: String): Meta? { beforeStat(); return File(root, path).takeIf { it.isFile }?.let { Meta(false, it.length(), it.lastModified()) } }
    override fun mkdir(path: String) { File(root, path).mkdirs() }
    override fun delete(path: String) { if (!File(root, path).deleteRecursively()) error("weg") }
}

class FolderSyncTest {
    private val tmp = Files.createTempDirectory("sync").toFile()
    private val local = File(tmp, "linux").apply { mkdirs() }
    private val phone = File(tmp, "handy").apply { mkdirs() }
    private val remote = DirRemote(phone)
    private var state = FolderSync.State()
    private var t = 1_000_000L

    @After fun weg() { tmp.deleteRecursively() }

    private fun sync(answer: FolderSync.Answer? = null): FolderSync.Report {
        val r = FolderSync(local, remote, state).run(answer)
        // Stand muss gespeichert und wieder gelesen genauso funktionieren
        state = FolderSync.State.decode(state.encode())
        return r
    }
    private fun put(dir: File, p: String, text: String) = File(dir, p).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(t); t += 1000 }
    private fun read(dir: File, p: String) = File(dir, p).readText()

    @Test fun ersterAbgleichInBeideRichtungen() {
        put(phone, "Camera/a.jpg", "A")
        put(local, "notizen/b.txt", "B")
        val r = sync()
        assertEquals("A", read(local, "Camera/a.jpg"))
        assertEquals("B", read(phone, "notizen/b.txt"))
        assertEquals(1, r.down); assertEquals(1, r.up)
        // Zweiter Lauf: nichts mehr zu tun
        val r2 = sync()
        assertEquals(0, r2.down + r2.up + r2.deletedLocal + r2.deletedRemote)
    }

    @Test fun aenderungenWandernMit() {
        put(phone, "a.txt", "1"); sync()
        put(local, "a.txt", "zwei"); assertEquals(1, sync().up)
        assertEquals("zwei", read(phone, "a.txt"))
        put(phone, "a.txt", "drei!"); assertEquals(1, sync().down)
        assertEquals("drei!", read(local, "a.txt"))
    }

    @Test fun konfliktVerliertNichts() {
        put(phone, "a.txt", "alt"); sync()
        put(local, "a.txt", "linux")
        put(phone, "a.txt", "handy!")
        val r = sync()
        assertEquals(listOf("a.txt"), r.conflicts)
        assertEquals("linux", read(local, "a.txt"))
        assertEquals("linux", read(phone, "a.txt"))
        assertEquals("handy!", read(local, "a (from phone).txt"))
        // Die Konfliktkopie geht beim nächsten Mal auch aufs Handy
        sync()
        assertEquals("handy!", read(phone, "a (from phone).txt"))
    }

    @Test fun loeschenInBeideRichtungen() {
        put(phone, "x/a.txt", "a"); put(phone, "x/b.txt", "b"); put(phone, "c.txt", "c"); sync()
        File(local, "x").deleteRecursively()
        File(phone, "c.txt").delete()
        val r = sync()
        assertFalse(File(phone, "x").exists())
        assertFalse(File(local, "c.txt").exists())
        assertEquals(2, r.deletedRemote); assertEquals(1, r.deletedLocal)
        assertTrue(r.errors.toString(), r.errors.isEmpty())
    }

    @Test fun ordnerMitNeuemBleibt() {
        put(phone, "x/a.txt", "a"); sync()
        File(local, "x").deleteRecursively()
        put(phone, "x/neu.txt", "neu")
        sync()
        // a.txt ist weg (in Linux gelöscht), neu.txt kam nach Linux, der Ordner blieb auf dem Handy
        assertFalse(File(phone, "x/a.txt").exists())
        assertEquals("neu", read(phone, "x/neu.txt"))
        assertEquals("neu", read(local, "x/neu.txt"))
    }

    @Test fun zuVieleLoeschungenWerdenGestoppt() {
        for (i in 1..30) put(phone, "f$i.txt", "$i")
        sync()
        // Handy-Ordner plötzlich leer (Freigabe weg, Karte raus): Linux-Kopie bleibt
        phone.listFiles()!!.forEach { it.delete() }
        val r = sync()
        assertTrue(r.guarded)
        assertEquals(30, local.list()!!.size)
        // Einzelne Löschung geht weiter normal
        phone.listFiles()!!.forEach { it.delete() }
        for (i in 1..30) put(phone, "f$i.txt", "$i")
        state = FolderSync.State(); sync()
        File(phone, "f1.txt").delete()
        assertFalse(sync().guarded)
        assertFalse(File(local, "f1.txt").exists())
    }

    @Test fun konfliktNameMitUndOhneEndung() {
        assertEquals("bild (from phone).jpg", FolderSync.conflictName("bild.jpg"))
        assertEquals("README (from phone)", FolderSync.conflictName("README"))
        assertEquals(".bashrc (from phone)", FolderSync.conflictName(".bashrc"))
    }

    /** Linux neu installiert oder Modus gewechselt: die Originale auf dem Handy dürfen nicht weg. */
    @Test fun fehlendeKopieLoeschtNichtsAufDemHandy() {
        put(phone, "a.txt", "a"); put(phone, "x/b.txt", "b"); sync()
        local.deleteRecursively()
        val r = sync()
        assertEquals(0, r.deletedRemote)
        assertEquals("a", read(phone, "a.txt"))
        assertEquals("b", read(local, "x/b.txt"))
    }

    @Test fun leereSeiteLoeschtNichts() {
        put(phone, "a.txt", "a"); put(phone, "b.txt", "b"); sync()
        local.listFiles()!!.forEach { it.delete() }
        val r = sync()
        assertTrue(r.guarded)
        assertEquals(2, phone.list()!!.size)
    }

    @Test fun gleicherInhaltIstKeinKonflikt() {
        put(phone, "a.txt", "gleich"); put(local, "a.txt", "gleich")
        put(phone, "b.txt", "eins"); put(local, "b.txt", "zwei")
        val r = sync()
        assertEquals(listOf("b.txt"), r.conflicts)
        assertEquals(setOf("a.txt", "b.txt", "b (from phone).txt"), local.list()!!.toSet())
        assertEquals("eins", read(local, "b (from phone).txt"))
    }

    @Test fun symlinkZaehltNichtAlsGeloescht() {
        put(phone, "a.txt", "a"); put(phone, "b.txt", "b"); sync()
        File(local, "a.txt").delete()
        Files.createSymbolicLink(File(local, "a.txt").toPath(), java.nio.file.Paths.get("/etc/hostname"))
        sync()
        assertEquals("a", read(phone, "a.txt"))
        assertTrue(Files.isSymbolicLink(File(local, "a.txt").toPath()))
    }

    // ---------- geändert auf der einen, gelöscht auf der anderen Seite (Fund vom P30-Test) ----------

    @Test fun inLinuxGeaendertAufDemHandyGeloescht() {
        put(phone, "a.txt", "alt"); put(phone, "b.txt", "b"); sync()
        put(local, "a.txt", "neue fassung")
        File(phone, "a.txt").delete()
        val r = sync()
        assertEquals("neue fassung", read(local, "a.txt"))
        assertEquals("neue fassung", read(phone, "a.txt"))
        assertEquals(0, r.deletedLocal)
        assertEquals(0, sync().let { it.up + it.down + it.deletedLocal + it.deletedRemote })
    }

    @Test fun aufDemHandyGeaendertInLinuxGeloescht() {
        put(phone, "a.txt", "alt"); put(phone, "b.txt", "b"); sync()
        put(phone, "a.txt", "neue fassung")
        File(local, "a.txt").delete()
        val r = sync()
        assertEquals("neue fassung", read(local, "a.txt"))
        assertEquals("neue fassung", read(phone, "a.txt"))
        assertEquals(0, r.deletedRemote)
    }

    @Test fun geaendertesImGeloeschtenOrdner() {
        put(phone, "x/y/a.txt", "alt"); put(phone, "x/y/weg.txt", "w"); put(phone, "c.txt", "c"); sync()
        File(phone, "x").deleteRecursively()
        put(local, "x/y/a.txt", "neue fassung"); put(local, "x/y/neu.txt", "neu")
        val r = sync()
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertEquals("neue fassung", read(phone, "x/y/a.txt"))
        assertEquals("neu", read(phone, "x/y/neu.txt"))
        // was unverändert war, ist wirklich gelöscht
        assertFalse(File(local, "x/y/weg.txt").exists())
        // und andersherum
        File(local, "x").deleteRecursively()
        put(phone, "x/y/a.txt", "vom handy")
        val r2 = sync()
        assertTrue(r2.errors.toString(), r2.errors.isEmpty())
        assertEquals("vom handy", read(local, "x/y/a.txt"))
        assertFalse(File(phone, "x/y/neu.txt").exists())
        assertEquals(0, sync().let { it.up + it.down + it.deletedLocal + it.deletedRemote })
    }

    /** Eine andere App schreibt die Datei, während der Durchlauf schon läuft. */
    @Test fun aenderungWaehrendDesDurchlaufs() {
        put(phone, "a.txt", "alt"); put(phone, "b.txt", "b"); sync()
        File(local, "a.txt").delete()
        remote.beforeStat = { put(phone, "a.txt", "gerade geschrieben") }
        assertEquals(0, sync().deletedRemote)
        remote.beforeStat = {}
        assertEquals("gerade geschrieben", read(phone, "a.txt"))
        sync()
        assertEquals("gerade geschrieben", read(local, "a.txt"))
    }

    @Test fun geaenderteZaehlenNichtAlsLoeschung() {
        for (i in 1..12) put(phone, "f$i.txt", "$i")
        sync()
        // 11 von 12 fehlen auf dem Handy, sind in Linux aber alle neu geschrieben: nichts zu löschen, nichts zu bremsen
        for (i in 1..11) { File(phone, "f$i.txt").delete(); put(local, "f$i.txt", "neu $i") }
        val r = sync()
        assertFalse(r.guarded)
        assertEquals(12, phone.list()!!.size)
    }

    private fun vieleFehlen() {
        for (i in 1..200) put(phone, "f$i.txt", "$i")
        sync()
        for (i in 1..60) File(phone, "f$i.txt").delete()
    }

    @Test fun abFuenfzigWirdGefragt() {
        vieleFehlen()
        val r = sync()
        assertTrue(r.guarded)
        assertEquals(60, r.missingRemote); assertEquals(0, r.missingLocal)
        assertEquals(200, local.list()!!.size)
        // unbeantwortet bleibt es dabei
        assertTrue(sync().guarded)
        for (i in 61..61) File(phone, "f$i.txt").delete()
        assertEquals(61, sync().missingRemote)
    }

    @Test fun antwortLoeschen() {
        vieleFehlen(); sync()
        val r = sync(FolderSync.Answer.Delete(60))
        assertFalse(r.guarded)
        assertEquals(60, r.deletedLocal)
        assertEquals(140, local.list()!!.size)
        assertFalse(sync().guarded)
    }

    @Test fun antwortGiltNurFuerDieGezeigteZahl() {
        vieleFehlen(); sync()
        File(phone, "f99.txt").delete()
        assertTrue(sync(FolderSync.Answer.Delete(60)).guarded)
        assertEquals(200, local.list()!!.size)
    }

    @Test fun antwortZurueckholen() {
        vieleFehlen(); sync()
        val r = sync(FolderSync.Answer.Restore)
        assertFalse(r.guarded)
        assertEquals(60, r.up)
        assertEquals("7", read(phone, "f7.txt"))
        assertEquals(200, phone.list()!!.size)
        assertEquals(0, sync().let { it.up + it.down + it.deletedLocal + it.deletedRemote })
    }

    @Test fun namenDieAndroidNichtKann() {
        for (n in listOf("a:b.txt", "was?.txt", "q\"uo.txt", "te\\st", "a*b", "a<b", "a>b", "a|b", "tab\t.txt")) assertTrue(n, FileNames.androidProblem(n, emptyList()) != null)
        assertEquals(null, FileNames.androidProblem("Bild (2) äöü 'x'.jpg", listOf("bild.jpg")))
        assertTrue(FileNames.androidProblem("A.txt", listOf("a.txt")) != null)
    }
}
