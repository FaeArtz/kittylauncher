package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.ui.tr
import java.io.File

/**
 * Hält einen Linux-Ordner (~/handy/<Ordner>) und einen freigegebenen Handy-Ordner gleich, in beide
 * Richtungen. Android erlaubt kein echtes Einhängen, darum eine Kopie mit Abgleich.
 *
 * Woher es weiß, was sich geändert hat: der Stand vom letzten Abgleich ([State]) pro Datei, je Seite
 * Größe und Änderungszeit.
 * - nur eine Seite geändert → auf die andere kopieren
 * - beide geändert → Linux-Version bleibt unter dem Namen, die Handy-Version kommt als
 *   "name (vom handy).ext" daneben, nichts geht verloren
 * - beim letzten Mal da, jetzt auf einer Seite weg → auf der anderen löschen, aber nur, wenn sie dort seither
 *   unverändert ist. Sonst gewinnt die Änderung: die Datei (und ihr Ordner) kommt auf die andere Seite zurück
 * - zum ersten Mal auf einer Seite → auf die andere kopieren
 * - fehlt die Linux-Kopie ganz (Linux neu installiert, Modus gewechselt), gilt das nie als Löschen: der alte
 *   Stand wird vergessen und alles neu geholt
 * Sicherung: ist eine Seite plötzlich ganz leer oder würde ein Durchlauf mehr als die Hälfte (und über [DELETE_GUARD_MIN])
 * oder mehr als [DELETE_GUARD_MAX] Dateien löschen, löscht er nichts und fragt ([Answer]). So räumt ein leer gewordener
 * Ordner (Karte raus, Freigabe weg) nicht die Kopie leer.
 */
class FolderSync(private val local: File, private val remote: Remote, private val state: State) {
    data class Meta(val dir: Boolean, val size: Long, val mtime: Long)

    /** Die Handy-Seite. Pfade relativ, mit "/" getrennt. */
    interface Remote {
        fun list(): Map<String, Meta>
        fun read(path: String, dest: File)
        /** Schreibt [src] nach [path] (Ordner darüber gibt es schon) und gibt den neuen Stand zurück. */
        fun write(path: String, src: File): Meta
        /** Stand jetzt (nicht vom Auflisten); null = nicht zu ermitteln. */
        fun stat(path: String): Meta?
        fun mkdir(path: String)
        fun delete(path: String)
    }

    /** Stand nach dem letzten Abgleich: Pfad → (Linux, Handy). Ordner mit size = -1. */
    class State(val entries: MutableMap<String, Pair<Meta, Meta>> = linkedMapOf()) {
        fun encode(): String = entries.entries.joinToString("\n") { (p, v) ->
            listOf(p, v.first.dir, v.first.size, v.first.mtime, v.second.size, v.second.mtime).joinToString("\t")
        }

        companion object {
            fun decode(s: String): State {
                val m = linkedMapOf<String, Pair<Meta, Meta>>()
                for (l in s.lines()) {
                    val f = l.split('\t')
                    if (f.size != 6) continue
                    val dir = f[1] == "true"
                    m[f[0]] = Meta(dir, f[2].toLong(), f[3].toLong()) to Meta(dir, f[4].toLong(), f[5].toLong())
                }
                return State(m)
            }
        }
    }

    /** Antwort auf eine angehaltene Löschung. */
    sealed interface Answer {
        /** Ja, löschen; gilt nur bis zu so vielen Dateien, wie gezeigt wurden. */
        data class Delete(val upTo: Int) : Answer
        /** Nein: was auf einer Seite fehlt, von der anderen zurückholen. */
        data object Restore : Answer
    }

    data class Report(
        val down: Int = 0, val up: Int = 0, val deletedLocal: Int = 0, val deletedRemote: Int = 0,
        val conflicts: List<String> = emptyList(), val guarded: Boolean = false, val errors: List<String> = emptyList(),
        /** Bei [guarded]: so viele Dateien fehlen in Linux bzw. auf dem Handy, dazu ein paar Namen. */
        val missingLocal: Int = 0, val missingRemote: Int = 0, val examples: List<String> = emptyList(),
    )

    /** Symlinks in Linux: werden nicht abgeglichen, zählen aber auch nicht als gelöscht. */
    private val links = HashSet<String>()

    fun localTree(): Map<String, Meta> {
        links.clear()
        val out = sortedMapOf<String, Meta>()
        fun walk(d: File, prefix: String) {
            for (f in d.listFiles().orEmpty()) {
                val rel = prefix + f.name
                if (java.nio.file.Files.isSymbolicLink(f.toPath())) { links += rel; continue }
                // Rest eines abgebrochenen Durchlaufs
                if (f.name.startsWith(".") && f.name.endsWith(TMP)) { f.delete(); continue }
                if (f.isDirectory) { out[rel] = Meta(true, -1, 0); walk(f, "$rel/") }
                else out[rel] = Meta(false, f.length(), f.lastModified())
            }
        }
        if (local.isDirectory) walk(local, "")
        return out
    }

    private fun same(a: Meta, b: Meta) = a.dir == b.dir && (a.dir || (a.size == b.size && a.mtime == b.mtime))

    fun run(answer: Answer? = null): Report {
        if (!local.isDirectory) state.entries.clear()
        local.mkdirs()
        val loc = localTree()
        val rem = remote.list()
        val old = state.entries
        val next = linkedMapOf<String, Pair<Meta, Meta>>()
        var down = 0; var up = 0; var delL = 0; var delR = 0
        val conflicts = ArrayList<String>(); val errors = ArrayList<String>()
        val deleteLocal = ArrayList<String>(); val deleteRemote = ArrayList<String>()

        // Nur auf einer Seite da und dort neu oder seit dem letzten Mal geändert: bleibt, samt den Ordnern darüber
        fun alive(side: Map<String, Meta>, other: Map<String, Meta>, last: (Pair<Meta, Meta>) -> Meta): Set<String> {
            val out = HashSet<String>()
            for ((p, m) in side) {
                if (p in other || answer != Answer.Restore && old[p]?.let { same(m, last(it)) } == true) continue
                var q = p
                while (out.add(q) && '/' in q) q = q.substringBeforeLast('/')
            }
            return out
        }
        val aliveLocal = alive(loc, rem) { it.first }
        val aliveRemote = alive(rem, loc) { it.second }

        // Löschungen erst sammeln, dann prüfen, ob es zu viele sind
        val goneRemote = old.keys.filter { it in loc && it !in rem && it !in aliveLocal }   // auf dem Handy gelöscht → in Linux löschen
        val goneLocal = old.keys.filter { it in rem && it !in loc && it !in aliveRemote }   // in Linux gelöscht → auf dem Handy löschen
        val files = old.count { !it.value.first.dir }
        fun filesIn(n: Collection<String>) = n.filter { old[it]?.first?.dir == false }
        val missing = filesIn(goneRemote) + filesIn(goneLocal)
        fun tooMany(n: Collection<String>) = filesIn(n).size > maxOf(DELETE_GUARD_MIN, minOf(files / 2, DELETE_GUARD_MAX))
        fun emptied(side: Map<String, Meta>) = files > 1 && side.none { !it.value.dir }
        val guarded = missing.isNotEmpty() && (tooMany(goneRemote) || tooMany(goneLocal) || emptied(loc) || emptied(rem)) &&
            !(answer is Answer.Delete && missing.size <= answer.upTo)

        fun fileOf(p: String) = File(local, p)

        fun download(p: String, m: Meta, to: File = fileOf(p)) {
            to.parentFile?.mkdirs()
            val tmp = File(to.parentFile, ".${to.name}$TMP")
            remote.read(p, tmp)
            if (m.mtime > 0) tmp.setLastModified(m.mtime)
            if (!tmp.renameTo(to)) { to.delete(); tmp.renameTo(to) }
        }

        // Ordner zuerst, flache vor tiefen, damit Eltern immer existieren
        val all = (loc.keys + rem.keys + old.keys).toSortedSet(compareBy<String>({ it.count { c -> c == '/' } }, { it }))
        for (p in all) {
            val l = loc[p]; val r = rem[p]; val o = old[p]
            if (links.any { p == it || p.startsWith("$it/") }) { o?.let { next[p] = it }; continue }
            // Seit dem Auflisten in Linux geändert: nicht anfassen, der nächste Durchlauf sieht es
            if (l != null && !l.dir && !same(l, localMeta(p))) { o?.let { next[p] = it }; continue }
            try {
                when {
                    l != null && r != null -> {
                        if (l.dir || r.dir) {
                            if (l.dir && r.dir) next[p] = l to r
                            else { conflicts += p; errors += tr("{}: a folder on one side, a file on the other", p) }
                            continue
                        }
                        val changedL = o == null || !same(l, o.first)
                        val changedR = o == null || !same(r, o.second)
                        when {
                            changedL && !changedR -> next[p] = fileOf(p).let { f -> l to remote.write(p, f) }.also { up++ }
                            !changedL && changedR -> { download(p, r); next[p] = localMeta(p) to r; down++ }
                            !changedL && !changedR -> next[p] = l to r
                            else -> {
                                // Beide geändert oder zum ersten Mal gesehen: gleicher Inhalt ist kein Konflikt
                                val c = FileNames.unique(fileOf(p).parentFile!!, conflictName(p.substringAfterLast('/')))
                                download(p, r, c)
                                if (sameContent(c, fileOf(p))) { c.delete(); next[p] = l to r; continue }
                                // Linux behält den Namen, die Handy-Version bleibt daneben
                                conflicts += p
                                next[p] = l to remote.write(p, fileOf(p))
                                up++
                            }
                        }
                    }
                    l != null && r == null -> {
                        if (o != null && p !in aliveLocal) { if (guarded) next[p] = o else deleteLocal += p }
                        else if (l.dir) { remote.mkdir(p); next[p] = l to Meta(true, -1, 0) }
                        else { next[p] = l to remote.write(p, fileOf(p)); up++ }
                    }
                    l == null && r != null -> {
                        if (o != null && p !in aliveRemote) { if (guarded) next[p] = o else deleteRemote += p }
                        else if (r.dir) { fileOf(p).mkdirs(); next[p] = Meta(true, -1, 0) to r }
                        else { download(p, r); next[p] = localMeta(p) to r; down++ }
                    }
                    else -> {} // auf beiden Seiten weg: vergessen
                }
            } catch (e: Exception) {
                errors += "$p: ${e.message ?: e.javaClass.simpleName}"
                o?.let { next[p] = it }
            }
        }
        // Löschen von innen nach außen: erst die Dateien, dann die (dann leeren) Ordner
        val deep = compareByDescending<String> { it.count { c -> c == '/' } }.thenBy { it }
        for (p in deleteLocal.sortedWith(deep)) {
            val f = fileOf(p)
            // Ordner, in dem in Linux inzwischen Neues liegt, bleibt (das Neue geht beim nächsten Mal hoch)
            if (f.isDirectory && !f.list().isNullOrEmpty()) continue
            // Während dieses Durchlaufs geändert: nicht löschen, beim nächsten Mal zählt sie als geändert
            if (f.isFile && !same(loc.getValue(p), localMeta(p))) { next[p] = old.getValue(p); continue }
            if (f.delete() || !f.exists()) { if (!loc.getValue(p).dir) delL++ } else { errors += tr("{}: deleting failed", p); next[p] = old.getValue(p) }
        }
        for (p in deleteRemote.sortedWith(deep)) {
            // Handy-Ordner mit Neuem darin bleibt: SAF löscht Ordner samt Inhalt
            if (rem.getValue(p).dir && rem.keys.any { it.startsWith("$p/") && it !in deleteRemote }) { next[p] = old.getValue(p); continue }
            try {
                if (!rem.getValue(p).dir && remote.stat(p)?.let { same(it, rem.getValue(p)) } != true) { next[p] = old.getValue(p); continue }
                remote.delete(p); if (!rem.getValue(p).dir) delR++
            } catch (e: Exception) { errors += "$p: ${e.message ?: e.javaClass.simpleName}"; next[p] = old.getValue(p) }
        }
        state.entries.clear()
        state.entries.putAll(next)
        return Report(down, up, delL, delR, conflicts, guarded, errors,
            if (guarded) filesIn(goneLocal).size else 0, if (guarded) filesIn(goneRemote).size else 0, if (guarded) missing.take(3) else emptyList())
    }

    private fun localMeta(p: String): Meta = File(local, p).let { Meta(it.isDirectory, if (it.isDirectory) -1 else it.length(), if (it.isDirectory) 0 else it.lastModified()) }

    private fun sameContent(a: File, b: File): Boolean = a.length() == b.length() &&
        a.inputStream().buffered().use { x -> b.inputStream().buffered().use { y ->
            var c: Int
            do { c = x.read(); if (c != y.read()) return false } while (c >= 0)
            true
        } }

    companion object {
        const val DELETE_GUARD_MIN = 10
        const val DELETE_GUARD_MAX = 50
        private const val TMP = ".kitty-sync"

        fun conflictName(name: String): String {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            return name.substring(0, dot) + " (from phone)" + name.substring(dot)
        }
    }
}
