package art.faeartz.kittylauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class AndroidGroupsTest {
    private val none = -1
    private val social = 4
    private val productivity = 7

    @Test fun bekannteAppsVorAndroidsKategorie() {
        assertEquals(Group.Social, AndroidGroups.of("com.twitter.android", 5))
        assertEquals(Group.Internet, AndroidGroups.of("org.mozilla.firefox", social))
        assertEquals(Group.Money, AndroidGroups.of("com.revolut.revolut", productivity))
        assertEquals(Group.Navigation, AndroidGroups.of("com.google.android.apps.maps", none))
    }

    @Test fun laengsterEintragGewinnt() {
        assertEquals(Group.Internet, AndroidGroups.of("com.google.android.apps.docs", productivity))
        assertEquals(Group.Office, AndroidGroups.of("com.google.android.apps.docs.editors.sheets", productivity))
        assertEquals(Group.Navigation, AndroidGroups.of("com.ubercab", none))
        assertEquals(Group.Shopping, AndroidGroups.of("com.ubercab.eats", none))
    }

    @Test fun rolleWoerterKategorie() {
        assertEquals(Group.Internet, AndroidGroups.of("org.example.surf", social, Group.Internet))
        assertEquals(Group.Money, AndroidGroups.of("org.example.mybank", productivity))
        assertEquals(Group.Games, AndroidGroups.of("org.example.photo.puzzle", 0))
        assertEquals(Group.Tools, AndroidGroups.of("org.example.thing", productivity))
        assertEquals(Group.Tools, AndroidGroups.of("com.samsung.android.irgendwas", none))
        assertEquals(Group.Other, AndroidGroups.of("org.example.thing", none))
        // "=shop" meint das ganze Wort, nicht "workshop"
        assertEquals(Group.Other, AndroidGroups.of("org.example.workshop", none))
    }

    /** Zum Ansehen mit einer echten App-Liste ("paket kategorie" je Zeile): KITTY_APPS=<datei>, schreibt <datei>.out. */
    @Test fun echteListe() {
        val f = System.getenv("KITTY_APPS")?.let(::File)
        assumeTrue(f != null)
        val r = f!!.readLines().map { it.split(' ') }.groupBy({ AndroidGroups.of(it[0], it[1].toInt()) }, { it[0] })
        File(f.path + ".out").writeText(r.toSortedMap().entries.joinToString("\n") { (g, l) -> "$g ${l.size}: ${l.sorted().joinToString(" ")}" })
    }
}
