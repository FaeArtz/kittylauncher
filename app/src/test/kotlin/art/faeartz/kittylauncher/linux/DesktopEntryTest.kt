package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.apps.Group
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopEntryTest {
    // So wie foot sie mitbringt (gekürzt)
    private val foot = """
        [Desktop Entry]
        Type=Application
        Exec=foot
        Icon=foot
        Terminal=false
        Categories=System;TerminalEmulator;
        Keywords=shell;prompt;command;commandline;
        Name=Foot
        GenericName=Terminal
        Comment=A wayland native terminal emulator
    """.trimIndent()

    @Test fun footWirdGelesen() {
        val e = DesktopEntry.parse("org.codeberg.dnkl.foot", foot)!!
        assertEquals("Foot", e.name)
        assertEquals(listOf("foot"), e.argv())
        assertEquals("foot", e.icon)
        assertEquals(Group.Tools, Group.ofLinux(e.categories))
        assertTrue("shell" in e.keywords)
    }

    @Test fun deutscherNameUndAktionenIgnoriert() {
        val e = DesktopEntry.parse("firefox", """
            [Desktop Entry]
            Name=Firefox
            Name[de]=Firefox-Webbrowser
            Exec=/usr/lib/firefox/firefox %u
            Type=Application
            Categories=Network;WebBrowser;

            [Desktop Action new-private-window]
            Name=New Private Window
            Exec=/usr/lib/firefox/firefox --private-window %u
        """.trimIndent())!!
        assertEquals("Firefox-Webbrowser", e.name)
        assertEquals(listOf("/usr/lib/firefox/firefox"), e.argv())
        assertEquals(Group.Internet, Group.ofLinux(e.categories))
    }

    @Test fun versteckteUndNichtApps() {
        assertNull(DesktopEntry.parse("x", "[Desktop Entry]\nType=Application\nName=X\nExec=x\nNoDisplay=true"))
        assertNull(DesktopEntry.parse("x", "[Desktop Entry]\nType=Link\nName=X\nURL=https://x"))
        assertNull(DesktopEntry.parse("x", "[Desktop Entry]\nType=Application\nName=X"))
    }

    @Test fun execMitAnfuehrungUndFeldcodes() {
        assertEquals(listOf("sh", "-c", "echo hi there", "100%"), DesktopEntryParser.execArgs("""sh -c "echo hi there" 100%% %F"""))
        assertEquals(listOf("code", "--unity-launch"), DesktopEntryParser.execArgs("code --unity-launch %F"))
        assertEquals(listOf("app", "a\"b"), DesktopEntryParser.execArgs("""app "a\"b""""))
    }

    @Test fun gruppen() {
        assertEquals(Group.Communication, Group.ofLinux(listOf("Network", "Chat", "InstantMessaging")))
        assertEquals(Group.Development, Group.ofLinux(listOf("Development", "IDE", "TextEditor")))
        assertEquals(Group.Tools, Group.ofLinux(listOf("Utility", "TextEditor")))
        assertEquals(Group.Media, Group.ofLinux(listOf("AudioVideo", "Player")))
        assertEquals(Group.Other, Group.ofLinux(emptyList()))
    }
}
