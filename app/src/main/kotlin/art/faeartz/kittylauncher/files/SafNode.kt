package art.faeartz.kittylauncher.files

import android.content.ContentResolver
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import art.faeartz.kittylauncher.purr.PurrFolders
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Datei oder Ordner in einem freigegebenen Handy-Ordner. */
class SafNode(private val resolver: ContentResolver, private val folders: PurrFolders, val entry: PurrFolders.Entry) : Node {
    override val name get() = entry.name
    override val dir get() = entry.dir
    override val size get() = entry.size
    override val modified get() = entry.modified
    override val id get() = "${entry.tree.authority}:${entry.docId}"

    private fun node(e: PurrFolders.Entry) = SafNode(resolver, folders, e)

    override fun children(): List<Node> = folders.children(entry).map(::node)
    override fun input(): InputStream = resolver.openInputStream(entry.uri) ?: throw IOException("lesen ging nicht: $name")

    private fun make(name: String, mime: String): SafNode {
        val uri = DocumentsContract.createDocument(resolver, entry.uri, mime, name) ?: throw IOException("anlegen ging nicht: $name")
        return node(PurrFolders.Entry(entry.tree, DocumentsContract.getDocumentId(uri), name, mime, 0, 0))
    }

    override fun create(name: String): Pair<Node, OutputStream> {
        val n = make(name, PurrFolders.mimeOf(name))
        return n to (resolver.openOutputStream(n.entry.uri, "wt") ?: throw IOException("schreiben ging nicht: $name"))
    }

    override fun mkdir(name: String): Node = make(name, Document.MIME_TYPE_DIR)
    override fun delete() { if (!DocumentsContract.deleteDocument(resolver, entry.uri)) throw IOException("löschen ging nicht: $name") }
    // Gibt null zurück, wenn die ID gleich bleibt: kein Fehler
    override fun rename(newName: String) { DocumentsContract.renameDocument(resolver, entry.uri, newName) }
}
