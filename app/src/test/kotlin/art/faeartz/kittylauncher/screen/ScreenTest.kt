package art.faeartz.kittylauncher.screen

import org.junit.Assert.*
import org.junit.Test

class ScreenTest {
    private val own = "art.faeartz.kittylauncher"
    private val some = ScreenRules(own, false, setOf("org.notes", "com.android.settings", own))
    private val all = ScreenRules(own, true, emptySet())
    private val full = Box(0, 0, 1000, 2000)

    @Test fun nurAusgesuchteApps() {
        assertTrue(some.allowed("org.notes")); assertFalse(some.allowed("org.bank")); assertFalse(some.allowed(null))
        assertTrue(all.allowed("org.bank")); assertFalse(all.allowed(null))
    }

    /** Sonst könnte sich ein Agent selbst mehr erlauben; gilt auch für "alle Apps" und wenn sie jemand angehakt hat. */
    @Test fun gefaehrlichesIstImmerGesperrt() {
        for (r in listOf(some, all)) for (p in listOf(own, "android", "com.android.settings", "com.android.systemui", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.google.android.packageinstaller", "com.samsung.android.packageinstaller", "com.android.vending")) assertFalse(p, r.allowed(p))
    }

    /** Sonst könnte ein Agent in einem Hersteller-Laden Apps installieren. */
    @Test fun laedenMitStillemInstallierenSindGesperrt() {
        val r = ScreenRules(own, true, setOf("org.laden")) { it == "org.laden" }
        assertFalse(r.allowed("org.laden")); assertTrue(r.allowed("org.notes"))
        assertFalse(all.allowed("com.huawei.appmarket")); assertFalse(all.allowed("com.huawei.systemmanager"))
    }

    @Test fun beruehrungGehoertDemOberstenFenster() {
        val app = Win("org.notes", 1, full)
        val dialog = Win("com.google.android.permissioncontroller", 5, Box(100, 800, 900, 1200))
        val stop = Win(own, 9, Box(300, 0, 700, 80))
        val w = listOf(dialog, app, stop)
        assertTrue(some.mayTouch(w, 500, 300))
        assertFalse("Rechte-Dialog", all.mayTouch(w, 500, 1000))
        assertFalse("Stopp-Knopf", all.mayTouch(w, 500, 40))
        assertFalse("unbekanntes Fenster davor", all.mayTouch(w + Win(null, 7, full), 500, 300))
        assertFalse("außerhalb", all.mayTouch(w, 5000, 300))
    }

    @Test fun fotoZeigtNurFreigegebenes() {
        val m = some.mask(listOf(Win("org.bank", 3, Box(0, 1000, 1000, 2000)), Win("org.notes", 1, full), Win(null, 4, Box(0, 0, 1000, 50))))
        assertEquals(listOf(true, false, false), m.map { it.second })
        assertEquals(full, m[0].first)
    }

    private class N(
        override val text: String? = null, override val clickable: Boolean = false, override val children: List<UiNode> = emptyList(),
        override val editable: Boolean = false, override val scrollable: Boolean = false, override val password: Boolean = false,
        override val label: String? = null, override val hint: String? = null, override val visible: Boolean = true, override val checked: Boolean? = null,
        override val box: Box = Box(0, 0, 10, 20),
    ) : UiNode { override val role = ""; override val selected = false; override val enabled = true }

    @Test fun knopfNimmtDieTexteSeinerKinder() {
        val e = Outline.of(N(children = listOf(N("Titel"), N(clickable = true, children = listOf(N("Mia"), N(children = listOf(N("schläft"))))))))
        assertEquals(listOf("Titel", "Mia · schläft"), e.map { it.text })
        assertEquals(listOf(1, 2), e.map { it.id })
    }

    @Test fun zeileMitSchalterBleibtZweiteilig() {
        val e = Outline.of(N(clickable = true, children = listOf(N("WLAN"), N(clickable = true, checked = true, label = "an/aus"))))
        assertEquals(listOf("", "WLAN", "an/aus"), e.map { it.text })
        assertEquals(true, e[2].map()["checked"])
    }

    @Test fun passwortBleibtGeheim() {
        val e = Outline.of(N(children = listOf(N("hunter2", editable = true, password = true, hint = "Passwort"), N("••••", editable = true, password = true)))).map { it.map() }
        assertEquals(listOf("Passwort", ""), e.map { it["text"] })
        assertFalse(e.toString().contains("hunter2")); assertFalse(e.toString().contains("••"))
        // auch nicht über einen Knopf drumherum
        val b = Outline.of(N(clickable = true, children = listOf(N("hunter2", password = true))))
        assertFalse(b.any { "hunter2" in it.text })
    }

    @Test fun unsichtbaresUndEndlosesWirdBegrenzt() {
        assertTrue(Outline.of(N("weg", visible = false)).isEmpty())
        assertEquals(Outline.MAX, Outline.of(N(children = List(1000) { N("x$it") })).size)
    }
}
