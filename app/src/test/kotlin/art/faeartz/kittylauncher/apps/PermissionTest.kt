package art.faeartz.kittylauncher.apps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionTest {
    @Test fun `jede erlaubnis im manifest ist erklaert, und keine zu viel`() {
        val manifest = Regex("""<uses-permission\s+android:name="[\w.]+\.(\w+)"""").findAll(File("src/main/AndroidManifest.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(manifest, Permission.entries.flatMap { it.names.toList() }.toSet() + Permission.QUIET.keys)
    }
}
