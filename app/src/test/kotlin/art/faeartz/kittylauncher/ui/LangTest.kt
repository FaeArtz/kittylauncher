package art.faeartz.kittylauncher.ui

import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.apps.Group
import art.faeartz.kittylauncher.apps.Permission
import art.faeartz.kittylauncher.apps.SettingsPage
import art.faeartz.kittylauncher.cats.Care
import art.faeartz.kittylauncher.cats.CatLogic
import art.faeartz.kittylauncher.cats.Mode
import art.faeartz.kittylauncher.cats.Pattern
import art.faeartz.kittylauncher.cats.Pose
import art.faeartz.kittylauncher.gesture.Gesture
import art.faeartz.kittylauncher.keys.ShortcutAction
import art.faeartz.kittylauncher.linux.Packages
import art.faeartz.kittylauncher.owl.Side
import art.faeartz.kittylauncher.purr.Area
import art.faeartz.kittylauncher.voice.Model
import art.faeartz.kittylauncher.welcome.WelcomeStep
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LangTest {
    private val german = Lang.parse(File("src/main/assets/lang/de.tsv").readText())
    private val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" && it.name != "Lang.kt" }.toList()
    private val marked = Regex("""\btr\("((?:[^"\\]|\\.)*)"""")

    private fun plain(literal: String) = literal.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n")

    @After fun zurueck() = Lang.use(Lang.ENGLISH, emptyMap())

    @Test fun jederTextImCodeHatEineUebersetzung() {
        val missing = sources.flatMap { f -> marked.findAll(f.readText()).map { plain(it.groupValues[1]) } }.filter { it !in german }.distinct()
        assertEquals("in assets/lang/de.tsv nachtragen", emptyList<String>(), missing)
    }

    /** Ein ${'$'}wert im Text fände nie seine Übersetzung. */
    @Test fun werteStehenHinterDemText() =
        assertEquals(emptyList<String>(), sources.flatMap { f -> marked.findAll(f.readText()).map { it.groupValues[1] } }.filter { Regex("""(?<!\\)\$[{a-z]""").containsMatchIn(it) })

    @Test fun neueTexteGehenDurchTr() {
        val direct = Regex("""\b(?:Text|Section|Toggle|Choice|Link|OutlineButton|Hint|Body|Note|MenuEntry|Status)\((?:if \([^"]*\) )?"([a-z][^"]*)"""")
        val found = sources.filter { "/purr/" !in it.path }.flatMap { f -> direct.findAll(f.readText()).map { it.groupValues[1] } }
            .filter { it !in SAME && !it.startsWith("\${") }
        assertEquals("tr(…) fehlt", emptyList<String>(), found)
    }

    @Test fun listenUndNamenSindUebersetzt() {
        val packages = Packages.parse(File("src/main/assets/packages.json").readText())
        val texts = Gesture.entries.map { it.label } + Care.entries.flatMap { listOf(it.label, it.done) } + Mode.entries.map { it.label } + Pose.entries.map { it.label } +
            Pattern.entries.map { it.label } + Model.entries.flatMap { listOf(it.label, it.about) } + Look.entries.flatMap { listOf(it.label, it.about) } +
            Corners.entries.map { it.label } + art.faeartz.kittylauncher.icons.PixelStyle.entries.flatMap { listOf(it.label, it.about) } + Scene.entries.flatMap { listOf(it.label, it.about) } + SettingsPage.entries.flatMap { listOf(it.label, it.group) } +
            Permission.entries.flatMap { listOf(it.label, it.why) } + Group.entries.map { it.label } + Agent.entries.map { it.about } + ShortcutAction.entries.map { it.label } +
            WelcomeStep.entries.map { it.title } + Side.entries.map { it.label } + Area.entries.flatMap { listOf(it.label, it.about) } +
            art.faeartz.kittylauncher.linux.GuestLook.entries.flatMap { listOf(it.label, it.about) } + Pet.entries.map { it.label } +
            File("src/main/assets/widgets").listFiles()!!.map { art.faeartz.kittylauncher.owl.Shelf.about(it.readText()) } + petNames() +
            packages.flatMap { g -> listOf(g.title, g.note) + g.packages.map { it.description } }
        assertEquals(emptyList<String>(), texts.filter { it.isNotEmpty() && it !in german }.distinct())
    }

    /** Tiere, Futter und Fundstücke stehen in kitty-pet. */
    private fun petNames(): List<String> = File("../native/crates/kitty-pet/src").let { d ->
        Regex("""^ {4}[A-Z][A-Za-z]+ "([a-z]+)"""", RegexOption.MULTILINE).findAll(File(d, "species.rs").readText()).map { it.groupValues[1] }.toList() +
            Regex("""Find \{ id: "([a-z]+)"""").findAll(File(d, "scene.rs").readText()).map { it.groupValues[1] }
    }

    @Test fun platzhalterUndRandLeerzeichenPassen() = assertEquals(emptyList<String>(), german.filter { (en, de) ->
        en.split("{}").size != de.split("{}").size || en.takeWhile { it == ' ' } != de.takeWhile { it == ' ' } || en.takeLastWhile { it == ' ' } != de.takeLastWhile { it == ' ' }
    }.keys.toList())

    @Test fun ohneWahlEnglischUndUnbekanntesBleibtEnglisch() {
        assertEquals(Lang.ENGLISH, Lang.byId(null))
        assertEquals("3 files", tr("{} files", 3))
        Lang.use(Lang.GERMAN, mapOf("{} of {}" to "{} von {}"))
        assertEquals("2 von {}", tr("{} of {}", 2, "{}"))
        assertEquals("not there yet", tr("not there yet"))
    }

    @Test fun zeitenAufDeutsch() {
        Lang.use(Lang.GERMAN, german)
        val h = 3_600_000L
        assertEquals(listOf("gerade eben", "vor 5 Min.", "vor 3 Std.", "vor 3 Tagen"), listOf(0L, h / 12, 3 * h, 72 * h).map { CatLogic.ago(0, it) })
        assertEquals("3 Tage", CatLogic.span(72 * h))
        assertEquals("d. MMMM", datePattern("d MMMM"))
    }

    private companion object {
        /** Namen, die in jeder Sprache gleich heißen. */
        val SAME = setOf("kittylauncher", "sudo", "linux", "shell", "arch linux", "termux", "arch", "ok", "root")
    }
}
