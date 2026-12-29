package art.faeartz.kittylauncher.files

import art.faeartz.kittylauncher.ui.tr
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.purr.PurrFolders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** Wie Handy-Dateien im Linux erscheinen. Der Mensch wählt in den Einstellungen. */
enum class StorageMode(val id: String) {
    /** Kein ~/phone; /sdcard zeigt nur, was Linux selbst angelegt hat. */
    OFF("aus"),
    /** Freigegebene Ordner als abgeglichene Kopie in ~/phone/<Ordner>. */
    FOLDERS("ordner"),
    /** "Zugriff auf alle Dateien": ~/phone zeigt direkt auf /sdcard, ohne Kopie. */
    ALL("alles");

    companion object { fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: OFF }
}

/** ~/phone und der Abgleich der freigegebenen Ordner. */
class HandyFiles(private val app: KittyApp) {
    private val sp = app.getSharedPreferences("handy", android.content.Context.MODE_PRIVATE)
    var mode by mutableStateOf(StorageMode.byId(sp.getString("mode", null))); private set
    /** Letzter Abgleich, für die Einstellungen. */
    var status by mutableStateOf<String?>(null); private set
    var running by mutableStateOf(false); private set

    /** Angehaltene Löschung in einem Ordner: wartet auf die Antwort in den Einstellungen. */
    data class Question(val missingLocal: Int, val missingRemote: Int, val examples: List<String>) {
        val count get() = missingLocal + missingRemote
        val text get() = listOfNotNull(
            tr("{} files are missing on the phone", missingRemote).takeIf { missingRemote > 0 },
            tr("{} files are missing in linux", missingLocal).takeIf { missingLocal > 0 },
        ).joinToString(", ") + " (e.g. ${examples.joinToString()})"
    }
    var questions by mutableStateOf<Map<String, Question>>(emptyMap()); private set

    private val lock = Mutex()
    private var loop: Job? = null
    private val stateDir = File(app.filesDir, "sync")
    private val folders by lazy { PurrFolders(app.contentResolver) { app.purrPrefs.folders } }

    /** Hat die App "Zugriff auf alle Dateien" (Android 10: die alte Speicher-Erlaubnis)? */
    fun allFilesGranted(): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    fun choose(m: StorageMode) {
        mode = m
        sp.edit().putString("mode", m.id).apply()
        if (m != StorageMode.FOLDERS) ask(emptyMap())
        app.scope.launch(Dispatchers.IO) { applyLinks(); if (m == StorageMode.FOLDERS) syncNow() }
    }

    /** Das Home, in dem ~/phone liegt (Android-Seite): das des Benutzers, der im Linux arbeitet. */
    private fun home(): File = File(app.proot.rootfs, app.proot.home.removePrefix("/"))

    /**
     * ~/phone passend zum Modus: Link auf /sdcard, eigener Ordner oder nichts. Eine Kopie mit Inhalt wird nie
     * gelöscht, nur beiseitegelegt ("phone (copy)").
     */
    fun applyLinks() {
        if (!app.proot.installed) return
        val h = home()
        if (!h.isDirectory) return
        val effective = if (mode == StorageMode.ALL && !allFilesGranted()) StorageMode.OFF else mode
        moveOld(h, effective == StorageMode.FOLDERS)
        val handy = File(h, "phone")
        val path = handy.toPath()
        // Nur unser eigener Link darf weg; ein fremder wird wie eine Kopie beiseitegelegt
        val isLink = Files.isSymbolicLink(path) && Files.readSymbolicLink(path).toString() == "/sdcard"
        val foreign = Files.isSymbolicLink(path) && !isLink
        if (foreign && effective != StorageMode.OFF) handy.renameTo(FileNames.unique(h, tr("phone (copy)")))
        when (effective) {
            StorageMode.ALL -> {
                if (isLink) return
                if (handy.isDirectory) {
                    if (handy.list().isNullOrEmpty()) handy.delete() else handy.renameTo(FileNames.unique(h, tr("phone (copy)")))
                }
                Files.createSymbolicLink(path, java.nio.file.Paths.get("/sdcard"))
            }
            StorageMode.FOLDERS -> {
                if (isLink) Files.delete(path)
                handy.mkdirs()
            }
            StorageMode.OFF -> if (isLink) Files.delete(path)
        }
    }

    /** Alle freigegebenen Ordner einmal abgleichen. */
    suspend fun syncNow(answers: Map<String, FolderSync.Answer> = emptyMap()) = withContext(Dispatchers.IO) {
        if (mode != StorageMode.FOLDERS || !app.proot.installed) return@withContext
        lock.withLock {
            running = true
            try {
                applyLinks()
                stateDir.mkdirs()
                val names = app.purrPrefs.folders.keys
                // Stand von nicht mehr freigegebenen Ordnern vergessen (die Kopie in Linux bleibt)
                stateDir.listFiles()?.filter { it.nameWithoutExtension !in names }?.forEach { it.delete() }
                val parts = ArrayList<String>()
                val asked = LinkedHashMap<String, Question>()
                var errors = 0
                for (name in names) {
                    val root = folders.root(name)
                    if (root == null) { parts += tr("{}: not reachable", name); continue }
                    val stFile = File(stateDir, "$name.state")
                    val state = if (stFile.isFile) FolderSync.State.decode(stFile.readText()) else FolderSync.State()
                    val r = runCatching {
                        FolderSync(File(home(), "phone/$name"), SafRemote(app.contentResolver, folders, root), state).run(answers[name])
                    }.getOrElse { parts += "$name: ${it.message}"; questions[name]?.let { q -> asked[name] = q }; null } ?: continue
                    stFile.writeText(state.encode())
                    errors += r.errors.size
                    r.errors.firstOrNull()?.let { parts += "$name/$it" + if (r.errors.size > 1) tr(" (and {} more)", r.errors.size - 1) else "" }
                    val moved = r.down + r.up + r.deletedLocal + r.deletedRemote
                    if (r.guarded) { asked[name] = Question(r.missingLocal, r.missingRemote, r.examples); parts += tr("{}: waiting for your answer, nothing deleted", name) }
                    else if (r.conflicts.isNotEmpty()) parts += tr("{}: {} conflict(s), the phone's version is next to it as \"(from phone)\"", name, r.conflicts.size)
                    else if (moved > 0) parts += tr("{}: {} fetched, {} uploaded, {} deleted", name, r.down, r.up, r.deletedLocal + r.deletedRemote)
                }
                ask(asked)
                val time = java.time.LocalTime.now().withNano(0).toString()
                status = tr("last {}", time) + (if (errors > 0) tr(", {} errors", errors) else "") + (if (parts.isEmpty()) tr(", all in sync") else "\n" + parts.joinToString("\n"))
            } finally { running = false }
        }
    }

    /** Fragen merken und bei einer neuen (oder wenn mehr fehlt) einmal benachrichtigen, nicht jede Minute. */
    private fun ask(asked: Map<String, Question>) {
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        val fresh = asked.any { (name, q) -> q.count > (questions[name]?.count ?: 0) }
        questions = asked
        if (asked.isEmpty()) { nm.cancel(TAG, 0); return }
        if (!fresh || !nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(android.app.NotificationChannel(TAG, tr("Phone files: questions"), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.app.PendingIntent.getActivity(app, 0,
            art.faeartz.kittylauncher.apps.SettingsActivity.intent(app, art.faeartz.kittylauncher.apps.SettingsPage.FILES)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val text = asked.entries.joinToString("\n") { (name, q) -> "$name: ${q.text}" }
        nm.notify(TAG, 0, androidx.core.app.NotificationCompat.Builder(app, TAG)
            .setSmallIcon(art.faeartz.kittylauncher.R.drawable.ic_kitty)
            .setContentTitle(tr("many files are missing: delete or bring back?"))
            .setContentText(text).setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }

    /** Solange Linux läuft: alle [INTERVAL_MS] abgleichen. */
    fun startLoop() {
        if (loop?.isActive == true) return
        loop = app.scope.launch {
            while (isActive) {
                runCatching { syncNow() }
                delay(INTERVAL_MS)
            }
        }
    }

    fun stopLoop() { loop?.cancel(); loop = null }

    companion object {
        const val INTERVAL_MS = 60_000L
        private const val TAG = "handy-files"

        /**
         * Bis 0.1.0-beta.1 hieß ~/phone noch ~/handy: die Kopie einmal umbenennen ([folders]), damit der Abgleich
         * weitergeht. Gelöscht wird nur unser eigener Link auf /sdcard.
         */
        fun moveOld(home: File, folders: Boolean) {
            val old = File(home, "handy").toPath()
            val new = File(home, "phone").toPath()
            if (Files.isSymbolicLink(old)) { if (Files.readSymbolicLink(old).toString() == "/sdcard") Files.delete(old) }
            else if (folders && Files.isDirectory(old) && !Files.exists(new, java.nio.file.LinkOption.NOFOLLOW_LINKS)) Files.move(old, new)
        }
    }
}
