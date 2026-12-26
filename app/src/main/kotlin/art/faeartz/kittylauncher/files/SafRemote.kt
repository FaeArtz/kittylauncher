package art.faeartz.kittylauncher.files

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
        if ('/' !in path) root else byPath[path.substringBeforeLast('/')] ?: throw IOException("ordner fehlt: ${path.substringBeforeLast('/')}")

    override fun read(path: String, dest: File) {
        val e = byPath[path] ?: throw IOException("gibt es nicht mehr")
        resolver.openInputStream(e.uri)?.use { i -> dest.outputStream().use { i.copyTo(it) } } ?: throw IOException("lesen ging nicht")
    }

    override fun write(path: String, src: File): FolderSync.Meta {
        val name = path.substringAfterLast('/')
        val e = byPath[path] ?: run {
            val parent = parentOf(path)
            val uri = DocumentsContract.createDocument(resolver, parent.uri, PurrFolders.mimeOf(name), name) ?: throw IOException("anlegen ging nicht")
            PurrFolders.Entry(root.tree, DocumentsContract.getDocumentId(uri), name, "", 0, 0).also { byPath[path] = it }
        }
        resolver.openOutputStream(e.uri, "wt")?.use { o -> src.inputStream().use { it.copyTo(o) } } ?: throw IOException("schreiben ging nicht")
        return stat(e) ?: FolderSync.Meta(false, src.length(), System.currentTimeMillis())
    }

    private fun stat(e: PurrFolders.Entry): FolderSync.Meta? =
        resolver.query(e.uri, arrayOf(Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst()) FolderSync.Meta(false, if (c.isNull(0)) 0 else c.getLong(0), if (c.isNull(1)) 0 else c.getLong(1)) else null
        }

    override fun mkdir(path: String) {
        if (byPath[path]?.dir == true) return
        val name = path.substringAfterLast('/')
        val uri = DocumentsContract.createDocument(resolver, parentOf(path).uri, Document.MIME_TYPE_DIR, name) ?: throw IOException("ordner anlegen ging nicht")
        byPath[path] = PurrFolders.Entry(root.tree, DocumentsContract.getDocumentId(uri), name, Document.MIME_TYPE_DIR, 0, 0)
    }

    override fun delete(path: String) {
        val e = byPath[path] ?: return
        if (!DocumentsContract.deleteDocument(resolver, e.uri)) throw IOException("löschen ging nicht")
        byPath.remove(path)
    }
}
