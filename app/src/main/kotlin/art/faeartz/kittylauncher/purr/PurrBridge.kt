package art.faeartz.kittylauncher.purr

import android.os.FileObserver
import android.util.Log
import art.faeartz.kittylauncher.KittyApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Nimmt Anfragen von `purr` an: beobachtet $XDG_RUNTIME_DIR/purr (auf Android-Seite runtimeDir/purr).
 * Läuft, solange der App-Prozess lebt; proot ist sein Kind, ohne App gibt es also auch kein purr.
 */
class PurrBridge(private val app: KittyApp, private val scope: CoroutineScope) {
    val inbox = File(app.proot.runtimeDir, Purr.INBOX)
    val commands by lazy { PurrCommands(app, this) }
    private var observer: FileObserver? = null

    fun start() {
        if (observer != null) return
        inbox.mkdirs()
        // Reste von früher (abgebrochene Anfragen, alte Freigaben) räumen
        inbox.listFiles()?.forEach { art.faeartz.kittylauncher.files.Trees.delete(it) }
        observer = object : FileObserver(inbox, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || !path.endsWith(".req")) return
                val id = path.removeSuffix(".req")
                if (!Purr.validId(id)) return
                runCatching { File(inbox, "$id.ack").createNewFile() }
                scope.launch(Dispatchers.IO) { handle(id) }
            }
        }.also { it.startWatching() }
    }

    private suspend fun handle(id: String) {
        val req = File(inbox, "$id.req")
        val args = runCatching { Purr.parse(req.readText()) }.getOrNull().also { req.delete() } ?: return
        val reply = try {
            if (args.isEmpty()) Reply.Usage(Purr.usage(app.purrPrefs.areas))
            else commands.run(args[0], args.drop(1), File(inbox, "$id.in"), File(inbox, "$id.out"))
        } catch (e: SecurityException) {
            Reply.Denied("android hat es nicht erlaubt: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "purr ${args.firstOrNull()} ging schief", e)
            Reply.Error(e.message ?: e.javaClass.simpleName)
        }
        val tmp = File(inbox, ".$id.done.tmp")
        tmp.writeText(reply.encode())
        tmp.renameTo(File(inbox, "$id.done"))
    }

    /** Freigaben an andere Apps (share/open) bleiben bis zum nächsten App-Start liegen. */
    fun sharedDir(id: String) = File(inbox, "${Purr.SHARED}/$id").apply { mkdirs() }

    companion object { private const val TAG = "purr" }
}
