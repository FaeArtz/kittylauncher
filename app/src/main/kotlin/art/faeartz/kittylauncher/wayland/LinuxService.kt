package art.faeartz.kittylauncher.wayland

import art.faeartz.kittylauncher.ui.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.R
import art.faeartz.kittylauncher.linux.Bootstrap
import art.faeartz.kittylauncher.terminal.TerminalActivity
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hält Linux am Leben: Foreground-Service, damit Android den App-Prozess (und damit proot und alle
 * Gast-Programme) nicht wegräumt, sobald man in eine andere App wechselt. Startet den Compositor.
 */
class LinuxService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channels(this)
        ServiceCompat.startForeground(
            this, NOTIFY_ID, notification(this),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        running = this
    }

    private val app get() = application as KittyApp
    private var linux = false
    private var setup: Job? = null
    private var lastStart = 0

    /** Erst wenn Linux eingerichtet ist; während der Einrichtung hält der Service nur die App am Leben. */
    private fun startLinux() {
        if (linux) return
        linux = true
        startCompositor()
        app.proot.liveProc.start()
        app.handy.startLoop()
        app.sound.linuxRuns(true)
        update()
    }

    /** Zeigt den Fortschritt und geht am Ende wieder, wenn inzwischen niemand Linux gestartet hat. */
    private fun watchSetup() {
        if (setup?.isActive == true) return
        setup = app.scope.launch(Dispatchers.Main) {
            // Die Einrichtung startet knapp vor dem Service, kann aber noch bei "Idle" oder dem alten Fehler stehen
            withTimeoutOrNull(5000) { app.bootstrap.state.first { it is Bootstrap.State.Working || it is Bootstrap.State.Done } }
            app.bootstrap.state.takeWhile { it is Bootstrap.State.Working }.collect { update(); delay(700) }
            val end = app.bootstrap.state.value
            val text = if (end is Bootstrap.State.Failed) tr("Setup stopped: {}", end.message) else if (end is Bootstrap.State.Done) tr("Linux is ready") else null
            // Wer noch zusieht, braucht keine Nachricht
            if (!linux && text != null && app.wayland.foreground?.get() !is TerminalActivity) getSystemService(NotificationManager::class.java)
                .notify(NOTIFY_SETUP, NotificationCompat.Builder(this@LinuxService, CHANNEL_SERVICE).setSmallIcon(R.drawable.ic_kitty)
                    .setContentTitle(text).setContentIntent(open(this@LinuxService)).setAutoCancel(true).build())
            setup = null
            keepAwake()
            // Die letzte Nummer: auch tr("Cancel") kommt als eigener Start an
            if (!linux) stopSelf(lastStart)
        }
        keepAwake()
    }

    private var lock: PowerManager.WakeLock? = null

    /** Ohne Zeitgrenze: aus geht es über den Knopf, die Einstellung oder das Ende von Linux. */
    @android.annotation.SuppressLint("WakelockTimeout")
    private fun keepAwake() {
        val want = setup != null || linux && app.prefs.stayAwake
        if (want == (lock != null)) return
        if (want) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kittylauncher:linux")
            .apply { setReferenceCounted(false); acquire() }
        else { lock?.release(); lock = null }
    }

    private fun update() {
        keepAwake()
        getSystemService(NotificationManager::class.java).notify(NOTIFY_ID, notification(this))
    }

    override fun onDestroy() {
        running = null
        setup?.cancel()
        lock?.release()
        lock = null
        if (linux) {
            app.proot.liveProc.stop()
            app.handy.stopLoop()
            app.sound.linuxRuns(false)
        }
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (intent?.action == ACTION_SOUND) app.sound.resume()
        if (intent?.action == ACTION_STOP) {
            // Alles Linux beenden: der Prozess geht mit, auch der Compositor-Thread.
            stopSelf()
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        if (intent?.action == ACTION_AWAKE) { app.prefs.chooseStayAwake(!app.prefs.stayAwake); update() }
        if (intent?.action == ACTION_CANCEL) app.bootstrap.cancel()
        else if (app.proot.installed) startLinux() else watchSetup()
        return START_STICKY
    }

    private fun startCompositor() {
        app.proot.prepare()
        val xkb = Native.waylandXkbRoot()
        // libxkbcommon hat den Pfad einkompiliert; im Zweitprofil (anderer Nutzer) passt er nicht.
        val expected = File(filesDir, "xkb").canonicalPath
        if (runCatching { File(xkb).canonicalPath }.getOrNull() != expected) Log.w(TAG, "XKB path $xkb ≠ $expected, keyboard may be missing")
        // Smithay legt die Tastaturbelegung für ältere Clients (wl_seat < 7, z. B. GTK3) als Temp-Datei an; ohne
        // beschreibbaren Ordner scheitert das still, und das Programm bekommt nie eine Taste.
        android.system.Os.setenv("XDG_RUNTIME_DIR", app.proot.runtimeDir.path, true)
        val (w, h) = screenSize()
        val ok = Native.waylandStart(
            app.proot.waylandSocket.path, xkb, scaleFor(resources.displayMetrics.density), w, h, app.prefs.layout, app.wayland,
        )
        if (!ok) Log.e(TAG, "compositor does not start")
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    companion object {
        private const val TAG = "kitty-linux"
        const val CHANNEL_SERVICE = "linux"
        const val CHANNEL_WINDOWS = "windows"
        private const val NOTIFY_ID = 1
        private const val ACTION_STOP = "stop"
        private const val ACTION_SOUND = "sound"
        private const val ACTION_AWAKE = "awake"
        private const val ACTION_CANCEL = "cancel"
        private const val NOTIFY_SETUP = 3
        /** Nur zwischen onCreate und onDestroy gesetzt. */
        @android.annotation.SuppressLint("StaticFieldLeak") private var running: LinuxService? = null
        private var muted = false

        private fun open(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, TerminalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )

        /** Nach einer Änderung in den Einstellungen; tut nichts, solange Linux nicht läuft. */
        fun refresh(context: Context) = ContextCompat.getMainExecutor(context).execute { running?.update() }

        private fun notification(context: Context): Notification {
            val app = context.applicationContext as KittyApp
            val awake = app.prefs.stayAwake
            fun action(id: Int, name: String) =
                PendingIntent.getService(context, id, Intent(context, LinuxService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
            if (!app.proot.installed) {
                val s = app.bootstrap.state.value as? Bootstrap.State.Working
                return NotificationCompat.Builder(context, CHANNEL_SERVICE)
                    .setSmallIcon(R.drawable.ic_kitty).setContentTitle(tr("Setting up Linux")).setContentText(s?.step)
                    .setProgress(100, ((s?.progress ?: 0f) * 100).toInt(), s?.progress == null)
                    .setContentIntent(open(context)).setOnlyAlertOnce(true).setOngoing(true)
                    .addAction(0, tr("Cancel"), action(4, ACTION_CANCEL)).build()
            }
            return NotificationCompat.Builder(context, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_kitty)
                .setContentTitle(tr("Linux is running"))
                .setContentText(if (muted) tr("Its sound is off, another app is playing or your headphones are gone") else if (awake) tr("Your phone stays awake for it, even with the screen off") else tr("Arch Linux ARM and Wayland are active"))
                .setContentIntent(open(context)).setOnlyAlertOnce(true)
                .apply { if (muted) addAction(0, tr("Sound on"), action(2, ACTION_SOUND)) }
                .addAction(0, if (awake) tr("Let it sleep") else tr("Stay awake"), action(3, ACTION_AWAKE))
                .addAction(0, tr("Stop"), action(1, ACTION_STOP))
                .setOngoing(true)
                .build()
        }

        /** Linux ist still, weil das Handy den Ton jemand anderem gegeben hat: mit Knopf zum Zurückholen. */
        fun showMuted(context: Context, muted: Boolean) {
            this.muted = muted
            context.getSystemService(NotificationManager::class.java).notify(NOTIFY_ID, notification(context))
        }

        /** Wayland-Skalierung aus der Android-Dichte: Flip5 (2,625) → 2. */
        fun scaleFor(density: Float): Int = (density * 0.8f).roundToInt().coerceIn(1, 4)

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LinuxService::class.java))
        }

        fun channels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SERVICE, tr("Linux is running"), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WINDOWS, tr("New Linux windows"), NotificationManager.IMPORTANCE_HIGH))
        }
    }
}
