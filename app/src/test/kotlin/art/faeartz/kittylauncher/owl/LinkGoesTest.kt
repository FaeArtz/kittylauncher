package art.faeartz.kittylauncher.owl

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkGoesTest {
    @Test fun nurHttpsBleibtInDerKachel() {
        assertEquals(LinkGoes.PAGE, LinkGoes.of("HTTPS", tapped = false, mainFrame = true))
        for (s in listOf("http", "file", "content", "javascript", "data", "intent", "market", null)) assertEquals("$s", LinkGoes.NOWHERE, LinkGoes.of(s, true, true))
        assertEquals(LinkGoes.OTHER_APP, LinkGoes.of("mailto", true, true))
        // ohne Antippen oder aus einer Werbefläche heraus startet keine Seite eine App
        assertEquals(LinkGoes.NOWHERE, LinkGoes.of("tel", false, true))
        assertEquals(LinkGoes.NOWHERE, LinkGoes.of("tel", true, false))
    }

    @Test fun webseitenUndMusikSindRechte() {
        val r = JSONObject().put("pages", JSONArray(listOf("a.example"))).put("actions", JSONArray(listOf("media")))
        assertEquals(listOf(RightKinds.NET, RightKinds.ANDROID), RightKinds.used(r))
        assertEquals("a.example", RightKinds.added(JSONObject(), r).getJSONArray("pages").getString(0))
    }
}
