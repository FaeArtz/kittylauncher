package art.faeartz.kittylauncher.linux

import org.json.JSONObject
import java.io.File

/** Ein Paket in der Auswahl; Größe in MB mit den Abhängigkeiten, die im Image noch fehlen (ca.). */
data class PackageInfo(val name: String, val description: String, val mb: Int, val aur: Boolean = false)

data class PackageGroup(val id: String, val title: String, val note: String, val packages: List<PackageInfo>)

/**
 * Die Paketauswahl für Setup und Einstellungen. Die Liste kommt aus assets/packages.json
 * (scripts/package-sizes.py). Nichts ist vorausgewählt, und nichts kommt dazu, das nicht dasteht.
 */
object Packages {
    /** Was yay/paru zum Bauen brauchen; kommt automatisch mit und steht in der Auswahl als "kommt mit". */
    val AUR_NEEDS = listOf("base-devel", "git")

    /** Fehlt beim Start eines Fensters jede Schrift, werden diese angeboten: eine für Text, eine für Emojis. */
    val BASE_FONTS = listOf("ttf-dejavu", "noto-fonts-emoji")

    private val FONT_FILE = Regex("""\.(ttf|otf|ttc|pcf|pcf\.gz|pfb|woff2?)$""", RegexOption.IGNORE_CASE)

    /** Eine Schrift mit Buchstaben. Die Emoji-Schrift allein reicht nicht, damit wäre jeder Text ein Kästchen. */
    fun isTextFont(file: String): Boolean = FONT_FILE.containsMatchIn(file) && !file.contains("emoji", ignoreCase = true)

    fun parse(json: String): List<PackageGroup> {
        val groups = JSONObject(json).getJSONArray("groups")
        return (0 until groups.length()).map { i ->
            val g = groups.getJSONObject(i)
            val ps = g.getJSONArray("packages")
            PackageGroup(g.getString("id"), g.getString("title"), g.optString("note"), (0 until ps.length()).map { j ->
                val p = ps.getJSONObject(j)
                PackageInfo(p.getString("name"), p.optString("description"), p.optInt("mb"), p.optBoolean("aur"))
            })
        }
    }

    /** Auswahl plus das, was AUR-Helfer brauchen. */
    fun withNeeds(selected: Set<String>, groups: List<PackageGroup>): Set<String> {
        val aur = groups.flatMap { it.packages }.filter { it.aur }.map { it.name }
        return if (selected.any { it in aur }) selected + AUR_NEEDS else selected
    }

    /** Nur kommt mit, weil ein AUR-Helfer gewählt ist (für den Hinweis in der Liste). */
    fun pulledIn(selected: Set<String>, groups: List<PackageGroup>): Set<String> = withNeeds(selected, groups) - selected

    /** Obergrenze: gemeinsame Abhängigkeiten zählen mehrfach, darum "bis zu". */
    fun upToMb(selected: Set<String>, groups: List<PackageGroup>): Int {
        val all = withNeeds(selected, groups)
        val byName = groups.flatMap { it.packages }.associateBy { it.name }
        // yay/paru enthalten base-devel und git schon in ihrer Größe
        val aurChosen = all.any { byName[it]?.aur == true }
        return all.sumOf { n -> if (aurChosen && n in AUR_NEEDS) 0 else byName[n]?.mb ?: 0 }
    }

    /**
     * Befehl für die Änderung: pacman für Repo-Pakete, kitty-aur für yay/paru. [confirm] = false fürs Setup
     * (dort ist die Auswahl die Bestätigung), true in den Einstellungen: pacman fragt dann selbst.
     */
    fun command(install: Set<String>, remove: Set<String>, groups: List<PackageGroup>, confirm: Boolean): String {
        val aur = groups.flatMap { it.packages }.filter { it.aur }.map { it.name }.toSet()
        val yes = if (confirm) "" else " --noconfirm"
        val parts = mutableListOf<String>()
        val repo = (withNeeds(install, groups) - aur).sorted()
        if (repo.isNotEmpty()) parts += "pacman -S --needed$yes ${repo.joinToString(" ")}"
        val helpers = install.filter { it in aur }.sorted()
        when {
            helpers.size == 2 -> parts += "kitty-aur both"
            helpers.size == 1 -> parts += "kitty-aur ${helpers[0]}"
        }
        val gone = remove.filter { it !in aur }.sorted()
        val goneAur = remove.filter { it in aur }.sorted()
        val removeArgs = gone + goneAur.map { "$it-bin" }
        if (removeArgs.isNotEmpty()) {
            parts += "pacman -Rns$yes ${removeArgs.joinToString(" ")}"
            goneAur.forEach { parts += "rm -f /usr/local/bin/$it" }
        }
        return parts.joinToString(" && ")
    }

    /** Was davon im Gast installiert ist, aus pacmans lokaler Datenbank (ohne den Gast zu starten). */
    fun installed(rootfs: File, groups: List<PackageGroup>): Set<String> {
        val local = File(rootfs, "var/lib/pacman/local").list().orEmpty()
        val names = local.mapNotNull { Regex("""^(.+)-[^-]+-[^-]+$""").find(it)?.groupValues?.get(1) }.toSet()
        return groups.flatMap { it.packages }.filter { p ->
            p.name in names || (p.aur && "${p.name}-bin" in names)
        }.map { it.name }.toSet()
    }
}
