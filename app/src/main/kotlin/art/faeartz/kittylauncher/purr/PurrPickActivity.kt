package art.faeartz.kittylauncher.purr

import art.faeartz.kittylauncher.ui.tr
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import art.faeartz.kittylauncher.KittyApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** `purr pick`: Androids Dateiauswahl, unsichtbar davor. Kopiert das Gewählte in den Austauschordner. */
class PurrPickActivity : ComponentActivity() {
    private var key = -1
    private var answered = false

    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> deliver(uris) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        key = intent.getIntExtra(EXTRA_KEY, -1)
        if (pending[key] == null) { finish(); return }
        // Nach dem Drehen läuft die Auswahl schon, nicht noch eine öffnen
        if (savedInstanceState == null) runCatching { pick.launch(arrayOf("*/*")) }.onFailure { deliver(emptyList()) }
    }

    private fun deliver(uris: List<Uri>) {
        val p = pending.remove(key) ?: return finish()
        answered = true
        if (uris.isEmpty()) {
            p.done.complete(Reply.None(tr("nothing selected")))
            finish()
            return
        }
        (application as KittyApp).scope.launch(Dispatchers.IO) {
            val reply = runCatching {
                for (u in uris) {
                    val name = PurrFolders.safe(displayName(u) ?: u.lastPathSegment ?: "file")
                    contentResolver.openInputStream(u)?.use { i -> File(p.outDir, name).outputStream().use { i.copyTo(it) } }
                }
                Reply.Ok()
            }.getOrElse { Reply.Error(tr("copying failed: {}", it.message)) }
            p.done.complete(reply)
        }
        finish()
    }

    private fun displayName(u: Uri): String? = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }

    override fun onDestroy() {
        // Weggewischt, ohne zu wählen: das Skript nicht bis zum Zeitlimit warten lassen
        if (!answered && isFinishing) pending.remove(key)?.done?.complete(Reply.None(tr("selection cancelled")))
        super.onDestroy()
    }

    private class Pending(val outDir: File, val done: CompletableDeferred<Reply>)

    companion object {
        const val EXTRA_KEY = "key"
        private val pending = ConcurrentHashMap<Int, Pending>()
        private val next = AtomicInteger(1)

        fun register(outDir: File, done: CompletableDeferred<Reply>): Int =
            next.getAndIncrement().also { pending[it] = Pending(outDir, done) }
    }
}
