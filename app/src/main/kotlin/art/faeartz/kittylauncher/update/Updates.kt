package art.faeartz.kittylauncher.update

import art.faeartz.kittylauncher.ui.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.PackageInfoCompat
import art.faeartz.kittylauncher.BuildConfig
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.R
import art.faeartz.kittylauncher.apps.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Updates aus den GitHub-Veröffentlichungen. Geschaut wird höchstens einmal am Tag, geladen und installiert erst auf
 * Antippen. Die Prüfsumme kommt von GitHub; dass die APK von uns ist, prüft Android am Signaturschlüssel.
 */
class Updates(private val app: KittyApp) {
    private val sp = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    var auto by mutableStateOf(sp.getBoolean("auto", true)); private set
    var available by mutableStateOf<Release?>(null); private set
    var status by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set

    val current: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()

    fun chooseAuto(on: Boolean) {
        auto = on
        sp.edit().putBoolean("auto", on).apply()
    }

    /** Beim Zeigen des Startbildschirms: einmal am Tag still nachsehen, Bescheid geben bei einer neuen Version. */
    fun checkDaily() {
        val now = System.currentTimeMillis()
        if (!BuildConfig.SELF_UPDATE || !auto || busy || now - sp.getLong("checked", 0) in 0 until DAY) return
        sp.edit().putLong("checked", now).apply()
        app.scope.launch(Dispatchers.Main) {
            val r = runCatching { find() }.onFailure { Log.i(TAG, "check failed: ${it.message}") }.getOrNull() ?: return@launch
            available = r
            if (sp.getString("told", null) != r.tag) { sp.edit().putString("told", r.tag).apply(); tell(r) }
        }
    }

    fun checkNow() = work(tr("checking …")) {
        available = find()
        status = if (available == null) tr("up to date") else null
    }

    fun install() {
        val r = available ?: return
        if (busy) return
        // Vor dem Laden sagen, was danach sowieso nicht ginge
        if (BuildConfig.DEBUG) { status = tr("this is a test build. {}", REINSTALL); return }
        if (!app.packageManager.canRequestPackageInstalls()) {
            status = tr("allow kittylauncher to install apps, then come back and tap install again")
            val ask = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${app.packageName}"))
            runCatching { app.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        work(tr("downloading {} …", r.tag)) {
            val apk = withContext(Dispatchers.IO) { download(r) }
            status = tr("android will ask you in a moment")
            withContext(Dispatchers.IO) { commit(apk) }
        }
    }

    private fun work(first: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = first
        app.scope.launch(Dispatchers.Main) {
            try { block() } catch (e: Exception) {
                Log.w(TAG, "update", e)
                status = tr("failed: {}", e.message ?: e.javaClass.simpleName)
            } finally { busy = false }
        }
    }

    private suspend fun find(): Release? = withContext(Dispatchers.IO) {
        val c = open(API)
        try {
            when (val code = c.responseCode) {
                200 -> Releases.newer(current, Releases.parse(c.inputStream.bufferedReader().use { it.readText() }))
                404 -> error(tr("no release yet"))
                403, 429 -> error(tr("github says no right now, try again later"))
                else -> error(tr("github: http {}", code))
            }
        } finally { c.disconnect() }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        setRequestProperty("User-Agent", "kittylauncher")
    }

    private suspend fun download(r: Release): File {
        val out = File(app.cacheDir, "update.apk")
        val sum = MessageDigest.getInstance("SHA-256")
        val c = open(r.apkUrl)
        try {
            check(c.responseCode == 200) { tr("download: http {}", c.responseCode) }
            var got = 0L
            var shown = -1L
            c.inputStream.use { input -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    got += n
                    check(got <= r.size) { tr("the file is bigger than announced") }
                    sum.update(buf, 0, n)
                    o.write(buf, 0, n)
                    val pct = got * 100 / r.size
                    if (pct != shown) { shown = pct; withContext(Dispatchers.Main) { status = tr("downloading {} … {} %", r.tag, pct) } }
                }
            } }
        } finally { c.disconnect() }
        val sha = sum.digest().joinToString("") { "%02x".format(it) }
        if (sha != r.sha256) { out.delete(); error(tr("the checksum does not match")) }
        checkApk(out)
        return out
    }

    private fun checkApk(apk: File) {
        val pm = app.packageManager
        val new = pm.getPackageArchiveInfo(apk.path, 0) ?: error(tr("not a readable apk"))
        check(new.packageName == app.packageName) { tr("this is a different app: {}", new.packageName) }
        check(PackageInfoCompat.getLongVersionCode(new) > PackageInfoCompat.getLongVersionCode(pm.getPackageInfo(app.packageName, 0))) { tr("this version is not newer") }
    }

    /** Übergibt die APK an Android; das fragt den Menschen und meldet sich bei [UpdateReceiver]. */
    private fun commit(apk: File) {
        val pi = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
        }
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { s ->
                s.openWrite("kittylauncher.apk", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                // Veränderlich, weil Android sein Ergebnis hineinschreibt; der Empfänger ist fest benannt
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw e
        } finally { apk.delete() }
    }

    private fun tell(r: Release) {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("updates"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(app, 0, SettingsActivity.intent(app, art.faeartz.kittylauncher.apps.SettingsPage.UPDATES)
            .setAction("update").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify(CHANNEL, 1, NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_kitty).setContentTitle(tr("kittylauncher {} is out", r.tag))
                .setContentText(tr("tap to see and install it")).setContentIntent(open).setAutoCancel(true).build())
        }
    }

    companion object {
        private const val TAG = "update"
        private const val CHANNEL = "updates"
        private const val DAY = 24 * 3600_000L
        val REINSTALL get() = tr("android can't update it: save a backup, uninstall it, install the release from github and restore")
        const val REPO = "https://github.com/FaeArtz/kittylauncher"
        private const val API = "https://api.github.com/repos/FaeArtz/kittylauncher/releases?per_page=10"
    }
}

/** Rückmeldung von Androids Installer: Rückfrage zeigen oder den Fehler nennen. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as KittyApp
        when (val s = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { app.updates.status = tr("android could not ask, please try again") }
            }
            PackageInstaller.STATUS_SUCCESS -> app.updates.status = tr("installed")
            PackageInstaller.STATUS_FAILURE_ABORTED -> app.updates.status = tr("cancelled")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                app.updates.status = tr("the installed app has a different signing key. {}", Updates.REINSTALL)
            else -> app.updates.status = tr("failed ({}): {}", s, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty())
        }
    }
}
