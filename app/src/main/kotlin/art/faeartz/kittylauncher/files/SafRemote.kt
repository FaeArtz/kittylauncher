package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.ui.tr
import android.content.ContentResolver
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import art.faeartz.kittylauncher.purr.PurrFolders
import java.io.File
import java.io.IOException

/** Die Handy-Seite von [FolderSync]: ein freigegebener Ordner über das Storage Access Framework. */
class SafRemote(private val resolver: ContentResolver, private val folders: PurrFolders, private val root: PurrFolders.Entry) : FolderSync.Remote {
    private val byPath = HashMap<String, PurrFolders.Entry>()

    override fun list(): Map<String, FolderSync.Meta> {
        byPath.clear()
        val out = sortedMapOf<String, FolderSync.Meta>()
        fun walk(e: PurrFolders.Entry, pre: String) {
            for (c in folders.children(e)) {
                val rel = pre + PurrFolders.safe(c.name)
                byPath[rel] = c
                if (c.dir) { out[rel] = FolderSync.Meta(true, -1, 0); walk(c, "$rel/") }
                else out[rel] = FolderSync.Meta(false, c.size, c.modified)
            }
        }
        walk(root, "")
        return out
    }

    private fun parentOf(path: String): PurrFolders.Entry =
        if ('/' !in path) root else byPath[path.substringBeforeLast('/')] ?: throw IOException(tr("folder missing: {}", path.substringBeforeLast('/')))

    override fun read(path: String, dest: File) {
        val e = byPath[path] ?: throw IOException(tr("no longer exists"))
        resolver.openInputStream(e.uri)?.use { i -> dest.outputStream().use { i.copyTo(it) } } ?: throw IOException(tr("reading failed"))
    }

    override fun write(path: String, src: File): FolderSync.Meta {
        val name = path.substringAfterLast('/')
        val e = byPath[path] ?: run {
            create(path, PurrFolders.mimeOf(name)).also { byPath[path] = it }
        }
        resolver.openOutputStream(e.uri, "wt")?.use { o -> src.inputStream().use { it.copyTo(o) } } ?: throw IOException(tr("writing failed"))
        return stat(e) ?: FolderSync.Meta(false, src.length(), System.currentTimeMillis())
    }

    override fun stat(path: String): FolderSync.Meta? = byPath[path]?.let(::stat)

    private fun stat(e: PurrFolders.Entry): FolderSync.Meta? =
        resolver.query(e.uri, arrayOf(Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst()) FolderSync.Meta(false, if (c.isNull(0)) 0 else c.getLong(0), if (c.isNull(1)) 0 else c.getLong(1)) else null
        }

    override fun mkdir(path: String) {
        if (byPath[path]?.dir == true) return
        byPath[path] = create(path, Document.MIME_TYPE_DIR)
    }

    /**
     * Legt genau diesen Namen an oder gar nichts. Android ändert manche Namen still (q"x → q_x); der Abgleich hielte
     * die Datei beim nächsten Mal für gelöscht und würde sie in Linux umbenennen.
     */
    private fun create(path: String, mime: String): PurrFolders.Entry {
        val name = path.substringAfterLast('/')
        val dir = path.substringBeforeLast('/', "")
        val siblings = byPath.keys.filter { it.substringBeforeLast('/', "") == dir }.map { it.substringAfterLast('/') }
        FileNames.androidProblem(name, siblings)?.let { throw IOException(it) }
        val uri = DocumentsContract.createDocument(resolver, parentOf(path).uri, mime, name) ?: throw IOException(tr("creating failed"))
        val actual = resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        if (actual != null && actual != name) {
            DocumentsContract.deleteDocument(resolver, uri) // gerade erst von uns angelegt und noch leer
            throw IOException(tr("android would call it \"{}\", it stays in linux only", actual))
        }
        return PurrFolders.Entry(root.tree, DocumentsContract.getDocumentId(uri), name, mime, 0, 0)
    }

    override fun delete(path: String) {
        val e = byPath[path] ?: return
        if (!DocumentsContract.deleteDocument(resolver, e.uri)) throw IOException(tr("deleting failed"))
        byPath.remove(path)
    }
}
