package art.faeartz.kittylauncher

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuestScriptsTest {
    @Test fun jedesSkriptLiegtInDenAssets() {
        for (name in GUEST_SCRIPTS) {
            val f = File("src/main/assets/guest/$name")
            assertTrue("$name fehlt in assets/guest", f.isFile)
            assertTrue("$name braucht #!/bin/bash", f.readText().startsWith("#!/bin/bash\n"))
        }
    }
}
