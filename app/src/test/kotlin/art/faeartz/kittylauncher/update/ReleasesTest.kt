package art.faeartz.kittylauncher.update

import org.junit.Assert.*
import org.junit.Test

class ReleasesTest {
    private fun v(s: String) = Version.parse(s)!!

    @Test fun reihenfolge() {
        val order = listOf("0.1.0-alpha.9", "0.1.0-beta.1", "0.1.0-beta.2", "0.1.0-beta.10", "0.1.0", "0.1.1-beta.1", "0.2", "1.0.0")
        assertEquals(order, order.shuffled(java.util.Random(1)).sortedBy(::v))
        assertEquals(0, v("v1.0").compareTo(v("1.0.0")))
        assertNull(Version.parse("latest"))
    }

    private val sha = "ab".repeat(32)
    private fun rel(tag: String, digest: String? = "sha256:$sha", draft: Boolean = false, name: String = "k.apk", url: String = "https://x/k.apk") =
        """{"tag_name":"$tag","draft":$draft,"body":"neu","assets":[{"name":"quellen.tar.gz","size":5},{"name":"$name","size":9,"browser_download_url":"$url"${digest?.let { ",\"digest\":\"$it\"" } ?: ""}}]}"""

    @Test fun nurBrauchbare() {
        val all = Releases.parse("[${listOf(rel("v0.1.0-beta.2"), rel("v9", digest = null), rel("v8.0", draft = true), rel("v7.0", name = "k.zip"),
            rel("v6.0", url = "http://x/k.apk"), rel("nightly")).joinToString(",")}]")
        assertEquals(listOf("v0.1.0-beta.2"), all.map { it.tag })
        assertEquals(sha, all[0].sha256)
    }

    @Test fun nurNeuere() {
        val all = Releases.parse("[${rel("v0.1.0-beta.2")},${rel("v0.1.0-beta.3")}]")
        assertEquals("v0.1.0-beta.3", Releases.newer("0.1.0-beta.1", all)?.tag)
        assertNull(Releases.newer("0.1.0-beta.3", all))
        assertNull(Releases.newer("0.1.0", all))
        assertNull(Releases.newer("0.1.0-beta.1", emptyList()))
    }

    @Test fun fassungFuerFdroidZaehltNicht() {
        fun asset(n: String) = """{"name":"$n","digest":"sha256:${"a".repeat(64)}","size":5,"browser_download_url":"https://x.example/$n"}"""
        fun of(vararg n: String) = Releases.parse("""[{"tag_name":"v0.2.0","assets":[${n.joinToString(",", transform = ::asset)}]}]""").map { it.apkUrl }
        assertEquals(listOf("https://x.example/kittylauncher-0.2.0.apk"), of("kittylauncher_foss-0.2.0.apk", "kittylauncher-0.2.0.apk"))
        assertEquals(emptyList<String>(), of("kittylauncher_foss-0.2.0.apk"))
    }
}
