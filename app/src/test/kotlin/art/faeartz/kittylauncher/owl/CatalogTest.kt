package art.faeartz.kittylauncher.owl

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogTest {
    @Test fun nurImportiertesLaesstSichLoeschen() {
        val dir = File("/w")
        assertEquals(File("/w/koi.owl"), Catalog.fileOf(dir, "file:koi.owl"))
        for (id in listOf("asset:koi.owl", "store:koi", "file:../shared_prefs/x.owl", "file:", "file:x.xml", "koi.owl")) assertNull(id, Catalog.fileOf(dir, id))
    }
}
