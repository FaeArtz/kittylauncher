package art.faeartz.kittylauncher.purr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PurrTest {
    @Test fun anfrageMitZeilenumbruch() {
        assertEquals(listOf("notify", "build fertig", "zeile 1\nzeile 2"), Purr.parse("notify\u0000build fertig\u0000zeile 1\nzeile 2\u0000"))
        assertEquals(emptyList<String>(), Purr.parse(""))
    }

    @Test fun nurEigeneIds() {
        assertTrue(Purr.validId("123-4567-1766700000123456789"))
        assertFalse(Purr.validId("../x"))
        assertFalse(Purr.validId(".versteckt"))
        assertFalse(Purr.validId(""))
    }

    @Test fun pfadeOhneAusbruch() {
        assertEquals(listOf("Camera", "2026", "a.jpg"), Purr.splitPath("/Camera//2026/./a.jpg/"))
        assertNull(Purr.splitPath("Camera/../../etc"))
        assertEquals(emptyList<String>(), Purr.splitPath("/"))
    }

    @Test fun ordnernamen() {
        assertEquals("Camera", Purr.folderName("primary:DCIM/Camera", emptyList()))
        assertEquals("Camera-2", Purr.folderName("1234-ABCD:DCIM/Camera", listOf("Camera")))
        assertEquals("primary", Purr.folderName("primary:", emptyList()))
    }

    @Test fun befehleGehoerenZuBereichen() {
        assertEquals(Area.BASIS, Area.of("notify"))
        assertEquals(Area.FILES, Area.of("pick"))
        assertEquals(Area.CONTACTS, Area.of("contacts"))
        assertNull(Area.of("version"))
        // Jeder Befehl gehört genau einem Bereich
        val all = Area.entries.flatMap { it.commands }
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun exitCodes() {
        assertEquals(listOf(0, 1, 2, 3, 5, 6), listOf(Reply.Ok(), Reply.None(""), Reply.Usage(""), Reply.Denied(""), Reply.Error(""), Reply.NotNow("")).map { it.code })
        assertEquals("denied\nbereich aus", Reply.Denied("bereich aus").encode())
        assertEquals("ok\n[]", Reply.Ok("[]").encode())
        assertEquals("ok nur 50\n[]", Reply.Ok("[]", "nur 50").encode())
    }

    @Test fun gpsErstAbAndroid12() {
        assertFalse("gps" in Purr.locationProviders(29) || "gps" in Purr.locationProviders(30))
        assertEquals("fused", Purr.locationProviders(31).first())
    }

    /** CLAUDE.md als Link in ein Dotfiles-Repo, mit absolutem Linux-Pfad; einer davon kaputt. */
    @Test fun agentDateienAlsLinks() {
        val root = Files.createTempDirectory("rootfs").toFile()
        try {
            fun f(p: String) = java.io.File(root, p).apply { parentFile!!.mkdirs() }
            f("root/dotfiles/CLAUDE.md").writeText("meine regel\n")
            Files.createSymbolicLink(f("root/.claude/CLAUDE.md").toPath(), java.nio.file.Paths.get("/root/dotfiles/CLAUDE.md"))
            Files.createSymbolicLink(f("root/.config/opencode/AGENTS.md").toPath(), java.nio.file.Paths.get("AGENTS.md")) // Schleife
            PurrAgents.writeHome(root, "/root")
            assertTrue(f("root/dotfiles/CLAUDE.md").readText().let { it.startsWith("meine regel\n") && Purr.BLOCK_START in it })
            assertTrue(Files.isSymbolicLink(f("root/.claude/CLAUDE.md").toPath()))
            assertTrue(Purr.BLOCK_START in f("root/.codex/AGENTS.md").readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun hilfeZeigtAusgeschalteteBereiche() {
        val h = Purr.usage(setOf(Area.BASIS))
        assertTrue(h.contains("[basic]\n"))
        assertTrue(h.contains("[location] off, switch it on"))
    }

    @Test fun json() {
        assertEquals("""{"a":1,"b":[true,null,"x\"y\n"],"c":2.5,"d":3}""",
            Json.enc(linkedMapOf("a" to 1, "b" to listOf(true, null, "x\"y\n"), "c" to 2.5, "d" to 3.0)))
        assertEquals("\"\\u0001\"", Json.enc("\u0001"))
        assertEquals("null", Json.enc(Double.NaN))
    }

    @Test fun blockEinsetzenUndErsetzen() {
        val first = Purr.mergeBlock(null, "eins")
        assertEquals("${Purr.BLOCK_START}\neins\n${Purr.BLOCK_END}\n", first)
        val mine = "# meine regeln\n\nsei nett\n"
        val withBlock = Purr.mergeBlock(mine, "eins")
        assertTrue(withBlock.startsWith(mine))
        val again = Purr.mergeBlock(withBlock + "\nnoch was von mir\n", "zwei")
        assertTrue(again.startsWith(mine))
        assertTrue(again.contains("zwei") && !again.contains("eins"))
        assertTrue(again.endsWith("noch was von mir\n"))
        // Der deutsche Block von früher wird ersetzt, nicht verdoppelt
        val old = "meins\n\n" + Purr.OLD_BLOCK_START + "\nalter text\n" + Purr.BLOCK_END + "\nrest\n"
        assertEquals("meins\n\n" + Purr.BLOCK_START + "\nneu\n" + Purr.BLOCK_END + "\nrest\n", Purr.mergeBlock(old, "neu"))
        // Unverändert, wenn schon aktuell: dann schreibt PurrAgents nichts
        assertEquals(again, Purr.mergeBlock(again, "zwei"))
    }

    @Test fun agentDateienSchreibenOhneFremdesZuLoeschen() {
        val home = Files.createTempDirectory("home").toFile()
        try {
            val claude = java.io.File(home, ".claude/CLAUDE.md").apply { parentFile!!.mkdirs(); writeText("finns regel\n") }
            PurrAgents.writeHome(home, "/")
            assertTrue(claude.readText().startsWith("finns regel\n"))
            assertTrue(claude.readText().contains("purr notify"))
            for (rel in Purr.AGENT_FILES) assertTrue(rel, java.io.File(home, rel).readText().contains(Purr.BLOCK_START))
            val before = claude.readText()
            PurrAgents.writeHome(home, "/")
            assertEquals(before, claude.readText())
        } finally { home.deleteRecursively() }
    }
}
