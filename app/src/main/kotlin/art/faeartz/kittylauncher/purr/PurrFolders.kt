package art.faeartz.kittylauncher.purr

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException

/**
 * Freigegebene Handy-Ordner (Storage Access Framework). Die App fragt nach keiner Speicher-Erlaubnis:
 * der Mensch gibt einzelne Ordner in den Einstellungen frei, nur die erreicht Linux.
 */
class PurrFolders(private val resolver: ContentResolver, private val folders: () -> Map<String, Uri>) {
    data class Entry(val tree: Uri, val docId: String, val name: String, val mime: String, val size: Long, val modified: Long) {
        val dir get() = mime == Document.MIME_TYPE_DIR
        val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
    }

    private val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
    )

    fun children(e: Entry): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(e.tree, e.docId)
        val out = ArrayList<Entry>()
        // Keine Antwort ist ein Fehler, kein leerer Ordner: der Abgleich hielte sonst alles für gelöscht
        val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("ordner nicht lesbar: ${e.name}")
        cursor.use { c ->
            while (c.moveToNext()) out += Entry(
                e.tree, c.getString(0), c.getString(1) ?: "?", c.getString(2) ?: "",
                if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4),
            )
        }
        return out.sortedBy { it.name.lowercase() }
    }

    fun root(name: String): Entry? {
        val tree = folders()[name] ?: return null
        val id = DocumentsContract.getTreeDocumentId(tree)
        return Entry(tree, id, name, Document.MIME_TYPE_DIR, 0, 0)
    }

    /** "Ordner/a/b" → Eintrag; null, wenn es ihn nicht gibt. */
    fun find(path: String): Entry? {
        val parts = Purr.splitPath(path) ?: return null
        if (parts.isEmpty()) return null
        var cur = root(parts[0]) ?: return null
        for (p in parts.drop(1)) cur = children(cur).firstOrNull { it.name == p } ?: return null
        return cur
    }

    /** Wie [find], legt fehlende Unterordner aber an. Dazu der Pfad, wie er auf dem Handy wirklich heißt. */
    fun ensureDir(path: String): Pair<Entry, String>? {
        val parts = Purr.splitPath(path) ?: return null
        if (parts.isEmpty()) return null
        var cur = root(parts[0]) ?: return null
        val real = arrayListOf(parts[0])
        for (p in parts.drop(1)) {
            cur = children(cur).firstOrNull { it.name == p }
                ?: create(cur, p, Document.MIME_TYPE_DIR) ?: return null
            if (!cur.dir) return null
            real += cur.name
        }
        return cur to real.joinToString("/")
    }

    private fun create(parent: Entry, name: String, mime: String): Entry? {
        val uri = DocumentsContract.createDocument(resolver, parent.uri, mime, name) ?: return null
        // Android ändert manche Namen still (q"x → q_x, a.txt neben A.txt → a (1).txt): mit dem echten weiterarbeiten
        val actual = resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        return Entry(parent.tree, DocumentsContract.getDocumentId(uri), actual ?: name, mime, 0, 0)
    }

    /** Handy → Linux: Datei oder Ordner rekursiv nach [dest] (ein Name im Austauschordner). */
    fun copyOut(e: Entry, dest: File) {
        if (e.dir) {
            dest.mkdirs()
            for (c in children(e)) copyOut(c, File(dest, safe(c.name)))
        } else {
            resolver.openInputStream(e.uri)?.use { i -> dest.outputStream().use { i.copyTo(it) } }
                ?: throw IOException("lesen ging nicht: ${e.name}")
        }
    }

    /** Linux → Handy: [src] in den Ordner [parent]; vorhandene Dateien gleichen Namens werden überschrieben. Gibt die Namen zurück, wie sie auf dem Handy heißen. */
    fun copyIn(src: File, parent: Entry): List<String> {
        val written = ArrayList<String>()
        if (java.nio.file.Files.isSymbolicLink(src.toPath())) return written
        val existing = children(parent).firstOrNull { it.name == src.name }
        if (src.isDirectory) {
            val dir = existing?.takeIf { it.dir } ?: create(parent, src.name, Document.MIME_TYPE_DIR)
                ?: throw IOException("ordner anlegen ging nicht: ${src.name}")
            written += dir.name + "/"
            for (c in src.listFiles().orEmpty().sortedBy { it.name }) written += copyIn(c, dir).map { "${dir.name}/$it" }
        } else {
            val target = existing?.takeIf { !it.dir } ?: create(parent, src.name, mimeOf(src.name))
                ?: throw IOException("datei anlegen ging nicht: ${src.name}")
            resolver.openOutputStream(target.uri, "wt")?.use { o -> src.inputStream().use { it.copyTo(o) } }
                ?: throw IOException("schreiben ging nicht: ${src.name}")
            written += target.name
        }
        return written
    }

    companion object {
        fun mimeOf(name: String): String =
            android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"

        /** Dateinamen aus fremden Apps: kein "/" und nichts, was wie "." oder ".." aussieht. */
        fun safe(name: String): String = name.replace('/', '_').let { if (it == "." || it == ".." || it.isEmpty()) "_$it" else it }
    }
}
