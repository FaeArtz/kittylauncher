package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.ui.tr
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import art.faeartz.kittylauncher.KittyApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Linux" im Teilen-Menü anderer Apps: Dateien, Links und Text landen in ~/Downloads dessen, der im Linux
 * arbeitet. Nur aktiv, solange Linux eingerichtet ist ([setEnabled]).
 */
class ShareToLinuxActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KittyApp
        if (!app.proot.installed) { toast(tr("linux is not set up yet")); finish(); return }
        val uris = streams(intent)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        // Die Rechte an den URIs gelten nur, solange diese Activity lebt: hier kopieren, dann schließen
        app.scope.launch(Dispatchers.IO) {
            val dir = downloads(app)
            val saved = ArrayList<String>()
            val failed = runCatching {
                dir.mkdirs()
                for (u in uris) {
                    val f = FileNames.unique(dir, FileNames.clean(displayName(u) ?: u.lastPathSegment))
                    contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { i.copyTo(it) } } ?: continue
                    saved += f.name
                }
                if (uris.isEmpty() && text != null) {
                    val f = FileNames.unique(dir, FileNames.sharedText())
                    f.writeText(listOfNotNull(subject, text).joinToString("\n") + "\n")
                    saved += f.name
                }
            }.exceptionOrNull()
            withContext(Dispatchers.Main) {
                val where = "~/Downloads"
                toast(when {
                    failed != null -> tr("failed: {}", failed.message)
                    saved.isEmpty() -> tr("nothing to save")
                    saved.size == 1 -> tr("in linux: {}/{}", where, saved[0])
                    else -> tr("{} files in linux: {}", saved.size, where)
                })
                finish()
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_LONG).show()

    @Suppress("DEPRECATION")
    private fun streams(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE ->
            (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
        else -> emptyList()
    }

    private fun displayName(u: Uri): String? = runCatching {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    companion object {
        /** ~/Downloads im Gast, Android-Seite. */
        fun downloads(app: KittyApp): File = File(app.proot.rootfs, app.proot.home.removePrefix("/") + "/Downloads")

        fun setEnabled(context: Context, on: Boolean) {
            val c = ComponentName(context, ShareToLinuxActivity::class.java)
            val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (context.packageManager.getComponentEnabledSetting(c) != want)
                context.packageManager.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP)
        }
    }
}
