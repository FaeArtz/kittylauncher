package art.faeartz.kittylauncher.files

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
    /** Kein ~/handy; /sdcard zeigt nur, was Linux selbst angelegt hat. */
    OFF("aus"),
    /** Freigegebene Ordner als abgeglichene Kopie in ~/handy/<Ordner>. */
    FOLDERS("ordner"),
    /** "Zugriff auf alle Dateien": ~/handy zeigt direkt auf /sdcard, ohne Kopie. */
    ALL("alles");

    companion object { fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: OFF }
}

/** ~/handy und der Abgleich der freigegebenen Ordner. */
class HandyFiles(private val app: KittyApp) {
    private val sp = app.getSharedPreferences("handy", android.content.Context.MODE_PRIVATE)
    var mode by mutableStateOf(StorageMode.byId(sp.getString("mode", null))); private set
    /** Letzter Abgleich, für die Einstellungen. */
    var status by mutableStateOf<String?>(null); private set
    var running by mutableStateOf(false); private set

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
        app.scope.launch(Dispatchers.IO) { applyLinks(); if (m == StorageMode.FOLDERS) syncNow() }
    }

    /** Das Home, in dem ~/handy liegt (Android-Seite): das des Benutzers, der im Linux arbeitet. */
    private fun home(): File = File(app.proot.rootfs, app.proot.home.removePrefix("/"))

    /**
     * ~/handy passend zum Modus: Link auf /sdcard, eigener Ordner oder nichts. Eine Kopie mit Inhalt wird nie
     * gelöscht, nur beiseitegelegt ("handy (kopie)").
     */
    fun applyLinks() {
        if (!app.proot.installed) return
        val h = home()
        if (!h.isDirectory) return
        val handy = File(h, "handy")
        val path = handy.toPath()
        val isLink = Files.isSymbolicLink(path)
        val effective = if (mode == StorageMode.ALL && !allFilesGranted()) StorageMode.OFF else mode
        when (effective) {
            StorageMode.ALL -> {
                if (isLink && Files.readSymbolicLink(path).toString() == "/sdcard") return
                if (isLink) Files.delete(path)
                else if (handy.isDirectory) {
                    if (handy.list().isNullOrEmpty()) handy.delete() else handy.renameTo(FileNames.unique(h, "handy (kopie)"))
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
    suspend fun syncNow() = withContext(Dispatchers.IO) {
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
                var errors = 0
                for (name in names) {
                    val root = folders.root(name)
                    if (root == null) { parts += "$name: nicht erreichbar"; continue }
                    val stFile = File(stateDir, "$name.state")
                    val state = if (stFile.isFile) FolderSync.State.decode(stFile.readText()) else FolderSync.State()
                    val r = runCatching {
                        FolderSync(File(home(), "handy/$name"), SafRemote(app.contentResolver, folders, root), state).run()
                    }.getOrElse { parts += "$name: ${it.message}"; null } ?: continue
                    stFile.writeText(state.encode())
                    errors += r.errors.size
                    r.errors.firstOrNull()?.let { parts += "$name/$it" + if (r.errors.size > 1) " (und ${r.errors.size - 1} weitere)" else "" }
                    val moved = r.down + r.up + r.deletedLocal + r.deletedRemote
                    if (r.guarded) parts += "$name: viele dateien fehlen auf einer seite, nichts gelöscht (prüfen!)"
                    else if (r.conflicts.isNotEmpty()) parts += "$name: ${r.conflicts.size} konflikt(e), handy-version liegt als \"(vom handy)\" daneben"
                    else if (moved > 0) parts += "$name: ${r.down} geholt, ${r.up} hochgeladen, ${r.deletedLocal + r.deletedRemote} gelöscht"
                }
                val time = java.time.LocalTime.now().withNano(0).toString()
                status = "zuletzt $time" + (if (errors > 0) ", $errors fehler" else "") + (if (parts.isEmpty()) ", alles gleich" else "\n" + parts.joinToString("\n"))
            } finally { running = false }
        }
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

    companion object { const val INTERVAL_MS = 60_000L }
}
