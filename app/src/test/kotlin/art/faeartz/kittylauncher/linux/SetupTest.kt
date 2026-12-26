package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.agent.Agent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SetupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val groups = Packages.parse(
        """{"groups":[
          {"id":"werkzeuge","title":"werkzeuge","note":"","packages":[{"name":"btop","description":"","mb":2},{"name":"htop","description":"","mb":1}]},
          {"id":"entwickeln","title":"entwickeln","note":"","packages":[{"name":"base-devel","description":"","mb":600},{"name":"git","description":"","mb":128}]},
          {"id":"aur","title":"aur","note":"","packages":[{"name":"yay","description":"","mb":666,"aur":true},{"name":"paru","description":"","mb":665,"aur":true}]}
        ]}""",
    )

    @Test fun mitgeliefertesJsonPasst() {
        val f = File("src/main/assets/packages.json")
        val g = Packages.parse(f.readText())
        val names = g.flatMap { it.packages }.map { it.name }
        // der Normalfall
        for (n in listOf("ttf-dejavu", "ttf-ubuntu-font-family", "foot", "kitty", "alacritty", "konsole", "xfce4-terminal", "vim", "neovim", "btop", "htop", "base-devel", "git", "yay", "paru", "firefox")) {
            assertTrue(n, n in names)
        }
        assertTrue(g.flatMap { it.packages }.all { it.mb > 0 })
    }

    @Test fun schriftenFuerFenster() {
        val names = Packages.parse(File("src/main/assets/packages.json").readText()).flatMap { it.packages }.map { it.name }
        assertTrue("noto-fonts-emoji" in Packages.BASE_FONTS)
        assertTrue(names.containsAll(Packages.BASE_FONTS))
        assertTrue(Packages.isTextFont("DejaVuSans.ttf"))
        assertFalse(Packages.isTextFont("NotoColorEmoji.ttf"))
        assertFalse(Packages.isTextFont("fonts.dir"))
    }

    @Test fun aurHelferZiehenBaugruppeMit() {
        assertEquals(setOf("yay", "base-devel", "git"), Packages.withNeeds(setOf("yay"), groups))
        assertEquals(setOf("base-devel", "git"), Packages.pulledIn(setOf("yay"), groups))
        assertEquals(setOf("btop"), Packages.withNeeds(setOf("btop"), groups))
        assertEquals(emptySet<String>(), Packages.pulledIn(setOf("yay", "base-devel", "git"), groups))
        // Einstellungen: yay ist schon da, nichts kommt neu mit
        assertEquals(emptySet<String>(), Packages.pulledIn(setOf("yay", "htop") - setOf("yay"), groups))
    }

    @Test fun groesseOhneDoppelteBaugruppe() {
        assertEquals(3, Packages.upToMb(setOf("btop", "htop"), groups))
        // yay enthält base-devel und git schon
        assertEquals(666 + 2, Packages.upToMb(setOf("yay", "btop"), groups))
        assertEquals(728, Packages.upToMb(setOf("base-devel", "git"), groups))
    }

    @Test fun befehle() {
        assertEquals("pacman -S --needed --noconfirm btop htop", Packages.command(setOf("htop", "btop"), emptySet(), groups, confirm = false))
        assertEquals("pacman -S --needed --noconfirm base-devel git && kitty-aur both",
            Packages.command(setOf("yay", "paru"), emptySet(), groups, confirm = false))
        assertEquals("pacman -S --needed base-devel git && kitty-aur paru", Packages.command(setOf("paru"), emptySet(), groups, confirm = true))
        assertEquals("pacman -Rns htop yay-bin && rm -f /usr/local/bin/yay", Packages.command(emptySet(), setOf("yay", "htop"), groups, confirm = true))
        assertEquals("", Packages.command(emptySet(), emptySet(), groups, confirm = true))
    }

    @Test fun installiertAusLokalerDatenbank() {
        val local = File(tmp.root, "var/lib/pacman/local").apply { mkdirs() }
        File(local, "btop-1.4.0-1").mkdirs()
        File(local, "yay-bin-13.1.1-1").mkdirs()
        File(local, "htop-extra-1-1").mkdirs()
        assertEquals(setOf("btop", "yay"), Packages.installed(tmp.root, groups))
    }

    @Test fun benutzerPruefung() {
        assertNull(SetupChoice().problem(""))
        assertNull(SetupChoice(user = "finn").problem(""))
        assertEquals(SetupChoice.EMPTY_NAME, SetupChoice(user = "").problem(""))
        assertNull(SetupChoice(user = "_x").problem(""))
        assertTrue(SetupChoice(user = "Finn").problem("")!!.startsWith("name"))
        assertTrue(SetupChoice(user = "1x").problem("")!!.startsWith("name"))
        assertEquals("the system already uses that name (as an account or group)", SetupChoice(user = "alarm").problem(""))
        assertEquals("password: at least 4 characters", SetupChoice(user = "finn", sudo = Sudo.PASS, password = "abc").problem("abc"))
        assertEquals("the passwords don't match", SetupChoice(user = "finn", sudo = Sudo.PASS, password = "geheim").problem("geheim2"))
        assertNull(SetupChoice(user = "finn", sudo = Sudo.PASS, password = "geheim").problem("geheim"))
    }

    @Test fun benutzerSkriptOhnePasswortImText() {
        val s = SetupChoice(user = "finn", sudo = Sudo.PASS, password = "streng-geheim").userScript()
        assertFalse(s.contains("streng-geheim"))
        assertTrue(s.contains("read -r pw"))
        assertTrue(s.contains("useradd -m -G wheel -s /bin/bash finn"))
        assertTrue(s.contains("finn ALL=(ALL:ALL) ALL"))
        assertTrue(SetupChoice(user = "finn").userScript().contains("NOPASSWD"))
        assertTrue(SetupChoice(user = "finn", sudo = Sudo.NONE).userScript().contains("rm -f /etc/sudoers.d/10-kittylauncher"))
        assertEquals("", SetupChoice().userScript())
        assertEquals(setOf("sudo"), SetupChoice(user = "finn").extraPackages)
        assertEquals(emptySet<String>(), SetupChoice(user = "finn", sudo = Sudo.NONE).extraPackages)
        assertEquals(emptySet<String>(), SetupChoice().extraPackages)
    }

    @Test fun benutzerModusInProot() {
        val files = tmp.newFolder("files")
        val p = Proot(File("/lib"), files)
        assertNull(p.user)
        assertEquals("/root", p.home)
        assertEquals("foot", p.asUser("foot"))
        File(p.rootfs, Proot.USER_FILE).apply { parentFile?.mkdirs(); writeText("finn\n") }
        assertEquals("finn", p.user)
        assertEquals("/home/finn", p.home)
        assertEquals("/run/user/0", p.guestRuntimeDir) // ohne passwd-Eintrag
        File(p.rootfs, "etc").mkdirs()
        File(p.rootfs, "etc/passwd").writeText("root:x:0:0::/root:/bin/bash\nalarm:x:1000:1000::/home/alarm:/bin/bash\nfinn:x:1001:1001::/home/finn:/bin/bash\n")
        assertEquals(1001, p.uid)
        assertEquals("/run/user/1001", p.guestRuntimeDir)
        assertTrue(p.argv(listOf("true")).contains("${p.runtimeDir.path}:/run/user/1001"))
        assertTrue("XDG_RUNTIME_DIR=/run/user/1001" in p.guestEnv())
        assertTrue("SHELL=/bin/bash" in p.guestEnv())
        // fakeroot (makepkg) braucht System-V-IPC, das proot nachbildet
        assertTrue("--sysvipc" in p.argv(listOf("true")))
        val s = p.asUser("echo 'hi'")
        assertTrue(s, s.startsWith("exec su -l -w LANG,"))
        assertTrue(s, s.endsWith(" finn --session-command 'echo '\\''hi'\\'''"))
        // Shell: Reparatur als root, dann su
        val argv = p.shellArgv("htop").last()
        assertTrue(argv, argv.startsWith(Proot.ON_SHELL_START + "; exec su -l"))
        // kaputter Inhalt zählt nicht
        File(p.rootfs, Proot.USER_FILE).writeText("../x; rm -rf /")
        assertNull(p.user)
    }

    @Test fun rootTeilVorDerBenutzerShell() {
        val files = tmp.newFolder("f2")
        val p = Proot(File("/lib"), files)
        File(p.rootfs, Proot.USER_FILE).apply { parentFile?.mkdirs(); writeText("finn") }
        val last = p.shellArgv("claude", rootCommand = "pacman -S nodejs").last()
        // root-Teil läuft vor dem Wechsel zum Benutzer, ohne sudo
        assertTrue(last, last.startsWith(Proot.ON_SHELL_START + "; pacman -S nodejs; exec su -l"))
        assertTrue("sudo" !in last)
        assertEquals(Proot.ON_SHELL_START + "; exec su -l -w " + Proot.KEEP_ENV + " finn --session-command 'exec /bin/bash -l'", p.shellArgv().last())
    }
}
