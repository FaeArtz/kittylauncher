package art.faeartz.kittylauncher.backup

import art.faeartz.kittylauncher.ui.tr
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import art.faeartz.kittylauncher.HomeActivity
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.owl.RightKinds
import art.faeartz.kittylauncher.wayland.LinuxService
import art.faeartz.kittylauncher.welcome.WelcomeStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Sichern und Wiederherstellen. Eingespielt wird erst beim nächsten Start, bevor irgendetwas die Einstellungen liest:
 * laufende Widgets schrieben sonst ihre alten Werte darüber.
 */
class Backups(private val app: KittyApp) {
    /** Ein mitgebrachtes Widget und was es vom Handy oder Linux will. */
    class Wish(val name: String, val wants: String)

    private val before = File(app.filesDir, BEFORE)
    /** Zeitpunkt der letzten Wiederherstellung, solange man noch zurückkann. */
    val restoredAt: Long? get() = before.takeIf { it.isFile }?.lastModified()

    private fun collect(own: Boolean): Backup {
        val prefs = Fields.FILES.associateWith { Fields.clean(it, app.getSharedPreferences(it, Context.MODE_PRIVATE).all, own) }
        val files = LinkedHashMap<String, ByteArray>()
        fun take(path: String) {
            val f = File(app.filesDir, path)
            if (f.isFile && f.length() in 1..Backup.limit(path)) files[path] = f.readBytes()
        }
        take(Backup.CATS); take(Backup.PICTURE); take(Backup.MOTION)
        for (dir in WIDGETS + ICONS) File(app.filesDir, dir).list().orEmpty().sorted().forEach { take("$dir/$it") }
        return Backup(System.currentTimeMillis(), app.updates.current, prefs, files)
    }

    suspend fun save(to: Uri) = withContext(Dispatchers.IO) {
        val b = collect(own = false)
        // "wt": eine längere alte Datei an derselben Stelle wird sonst nur vorn überschrieben
        (app.contentResolver.openOutputStream(to, "wt") ?: error(tr("could not write there"))).use { b.write(it) }
        // Zurücklesen: eine kaputte Sicherung fiele sonst erst auf, wenn man sie braucht
        val back = open(to)
        check(back.placements.size == b.placements.size && back.files.keys == b.files.keys) { tr("the saved file is not complete") }
    }

    suspend fun open(from: Uri): Backup = withContext(Dispatchers.IO) {
        (app.contentResolver.openInputStream(from) ?: error(tr("could not open the file"))).use { Backup.read(it) }
    }

    /** Widgets, die auf diesem Handy neu sind und etwas dürfen wollen. */
    suspend fun wishes(b: Backup): List<Wish> = b.widgets.mapNotNull { (id, src) ->
        if (app.widgets.catalog.source(id) == src) return@mapNotNull null
        val name = id.substringAfter(':').removeSuffix(".owl")
        val r = runCatching { app.widgets.rights(src) }.getOrNull() ?: return@mapNotNull Wish(name, tr("could not be read"))
        fun list(k: String) = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val used = RightKinds.used(r)
        if (used.isEmpty()) null
        else Wish(name, (used.map(RightKinds::label) + (list("commands") + list("hosts") + list("pages") + list("files")).map { it.take(120) }).joinToString("\n"))
    }

    suspend fun restore(b: Backup, trust: Boolean) = withContext(Dispatchers.IO) {
        val w = app.widgets
        val next = b.withRevoked(Fields.revoked(b, trust, w.catalog::source, w.permissions::revoked))
        put(BEFORE, collect(own = true))
        put(STAGED, next)
        restart()
    }

    /** Zurück zum Stand vor der letzten Wiederherstellung, samt Geheimnissen. */
    suspend fun undo() = withContext(Dispatchers.IO) {
        check(before.renameTo(File(app.filesDir, STAGED_OWN))) { tr("could not go back") }
        restart()
    }

    private fun put(name: String, b: Backup) {
        val tmp = File(app.filesDir, "$name.tmp")
        tmp.outputStream().use { b.write(it) }
        check(tmp.renameTo(File(app.filesDir, name))) { tr("could not save it") }
    }

    private fun restart() {
        app.stopService(Intent(app, LinuxService::class.java))
        app.startActivity(Intent.makeRestartActivityTask(ComponentName(app, HomeActivity::class.java)))
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val BEFORE = "before-restore.zip"
        private const val STAGED = "restore.zip"
        private const val STAGED_OWN = "restore-own.zip"
        private val WIDGETS = listOf("widgets", "widgets/store")
        private const val ICONS = "icons"

        /** Beim Start, vor allem anderen. Geht etwas schief, startet der Launcher trotzdem. */
        fun applyStaged(context: Context) {
            for ((name, own) in listOf(STAGED to false, STAGED_OWN to true)) {
                val f = File(context.filesDir, name)
                if (!f.isFile) continue
                val b = runCatching { f.inputStream().use { Backup.read(it, own) } }
                // Erst weg damit: stürzte das Einspielen ab, käme der Launcher sonst nie wieder hoch
                f.delete()
                b.mapCatching { apply(context, it, own) }.onFailure { Log.e("backup", "restore failed", it) }
            }
        }

        private fun apply(context: Context, b: Backup, own: Boolean) {
            // Eine ältere Sicherung kennt keine Icon-Packs, selbst gezeichnete bleiben dann liegen
            for (dir in if (own) WIDGETS + ICONS else WIDGETS) File(context.filesDir, dir).listFiles().orEmpty().filter { it.isFile && Backup.limit("$dir/${it.name}") > 0 }.forEach { it.delete() }
            // Katzen und Bild fehlen in der Sicherung: die vom Handy behalten, außer beim Rückgängigmachen
            if (own) for (n in listOf(Backup.CATS, Backup.PICTURE, Backup.MOTION)) if (n !in b.files) File(context.filesDir, n).delete()
            for ((path, data) in b.files) File(context.filesDir, path).apply { parentFile?.mkdirs() }.writeBytes(data)
            for ((file, values) in b.prefs) {
                val sp = context.getSharedPreferences(file, Context.MODE_PRIVATE)
                val e = sp.edit()
                sp.all.keys.filter { Fields.known(file, it, own) }.forEach { e.remove(it) }
                for ((k, v) in values) when (v) {
                    is Boolean -> e.putBoolean(k, v)
                    is String -> e.putString(k, v)
                    is Float -> e.putFloat(k, v)
                    is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                }
                // Aus der Begrüßung heraus: weiter mit dem nächsten Schritt statt noch einmal "hello"
                if (file == "kitty" && !own && !sp.getBoolean("welcomed", false)) e.putString("welcomeStep", WelcomeStep.entries[1].name).putBoolean("welcomeRestored", true)
                check(e.commit()) { tr("could not save {}", file) }
            }
        }
    }
}
