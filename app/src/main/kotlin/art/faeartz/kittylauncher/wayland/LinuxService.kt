package art.faeartz.kittylauncher.wayland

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
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.R
import art.faeartz.kittylauncher.terminal.TerminalActivity
import java.io.File
import kotlin.math.roundToInt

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
            this, NOTIFY_ID, notification(this, muted = false),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        startCompositor()
        (application as KittyApp).proot.liveProc.start()
        (application as KittyApp).handy.startLoop()
        (application as KittyApp).sound.linuxRuns(true)
    }

    override fun onDestroy() {
        (application as KittyApp).proot.liveProc.stop()
        (application as KittyApp).handy.stopLoop()
        (application as KittyApp).sound.linuxRuns(false)
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SOUND) (application as KittyApp).sound.resume()
        if (intent?.action == ACTION_STOP) {
            // Alles Linux beenden: der Prozess geht mit, auch der Compositor-Thread.
            stopSelf()
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        return START_STICKY
    }

    private fun startCompositor() {
        val app = application as KittyApp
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

        private fun notification(context: Context, muted: Boolean): Notification {
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, TerminalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
            )
            fun action(id: Int, name: String) =
                PendingIntent.getService(context, id, Intent(context, LinuxService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(context, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_kitty)
                .setContentTitle("Linux is running")
                .setContentText(if (muted) "Its sound is off, another app is playing or your headphones are gone" else "Arch Linux ARM and Wayland are active")
                .setContentIntent(open)
                .apply { if (muted) addAction(0, "Sound on", action(2, ACTION_SOUND)) }
                .addAction(0, "Stop", action(1, ACTION_STOP))
                .setOngoing(true)
                .build()
        }

        /** Linux ist still, weil das Handy den Ton jemand anderem gegeben hat: mit Knopf zum Zurückholen. */
        fun showMuted(context: Context, muted: Boolean) {
            context.getSystemService(NotificationManager::class.java).notify(NOTIFY_ID, notification(context, muted))
        }

        /** Wayland-Skalierung aus der Android-Dichte: Flip5 (2,625) → 2. */
        fun scaleFor(density: Float): Int = (density * 0.8f).roundToInt().coerceIn(1, 4)

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LinuxService::class.java))
        }

        fun channels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SERVICE, "Linux is running", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WINDOWS, "New Linux windows", NotificationManager.IMPORTANCE_HIGH))
        }
    }
}
