package art.faeartz.kittylauncher.wayland

import art.faeartz.kittylauncher.ui.tr
import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.R
import java.lang.ref.WeakReference

/**
 * Empfängt Meldungen des Compositors (aus dessen Thread, Methodennamen fest in src/wayland.rs)
 * und macht daraus Android-Tasks: ein Linux-Fenster = eine LinuxWindowActivity in eigener Task.
 */
class WaylandHost(private val context: Context) {
    data class Info(val id: Int, var title: String, var appId: String)

    private val main = Handler(Looper.getMainLooper())
    val windows = mutableMapOf<Int, Info>()
    private val activities = mutableMapOf<Int, WeakReference<LinuxWindowActivity>>()
    /** Läuft gerade eine unserer Activities im Vordergrund? Nur dann darf Android Activities starten. */
    var foreground: WeakReference<Activity>? = null

    // ---- aus dem Compositor-Thread ----
    // Signaturen müssen exakt zu src/wayland.rs passen, auch der Rückgabetyp void: ein
    // `= main.post {}` gäbe Boolean zurück, und JNI fände die Methode nicht.

    @Suppress("unused") fun windowOpened(id: Int, title: String, appId: String) {
        main.post {
            windows[id] = Info(id, title, appId)
            open(id)
        }
    }

    @Suppress("unused") fun windowChanged(id: Int, title: String, appId: String) {
        main.post {
            windows[id]?.let { it.title = title; it.appId = appId }
            activities[id]?.get()?.updateTitle()
        }
    }

    @Suppress("unused") fun windowClosed(id: Int) {
        main.post {
            windows.remove(id)
            activities.remove(id)?.get()?.finishAndRemoveTask()
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFY_BASE + id)
        }
    }

    /** Zuletzt mit Linux ausgetauschter Text: nicht wieder zurückschicken. */
    @Volatile var lastClip: String? = null

    /** Eine Linux-App hat kopiert: in die Android-Zwischenablage (schreiben darf die App auch im Hintergrund). */
    @Suppress("unused") fun clipboardChanged(@Suppress("UNUSED_PARAMETER") id: Int, text: String) {
        main.post {
            if (text == lastClip) return@post
            lastClip = text
            val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return@post
            cm.setPrimaryClip(android.content.ClipData.newPlainText("linux", text))
        }
    }

    /**
     * Android-Zwischenablage an Linux geben. Lesen darf Android nur der App im Vordergrund mit Fokus,
     * darum ruft das ein Linux-Fenster, sobald es den Fokus hat und wenn sich die Ablage dann ändert.
     */
    fun pushClipboard() {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
        val text = runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString() }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: return
        if (text == lastClip) return
        lastClip = text
        Native.waylandClipboard(text)
    }

    // ---- Android-Seite ----

    fun register(id: Int, activity: LinuxWindowActivity) { activities[id] = WeakReference(activity) }
    fun unregister(id: Int, activity: LinuxWindowActivity) {
        if (activities[id]?.get() === activity) activities.remove(id)
    }

    fun intent(id: Int): Intent =
        Intent(context, LinuxWindowActivity::class.java)
            // Eigene URI pro Fenster, damit jedes seine eigene Task (und Karte in den Recents) bekommt
            .setData(Uri.parse("kitty://window/$id"))
            .putExtra(LinuxWindowActivity.EXTRA_ID, id)
            // Ohne MULTIPLE_TASK: dasselbe Fenster nochmal öffnen holt seine Task nach vorn statt eine zweite
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)

    private fun open(id: Int) {
        val fg = foreground?.get()
        if (fg != null && !fg.isFinishing) {
            fg.startActivity(intent(id))
            return
        }
        // Aus dem Hintergrund darf eine App keine Activity starten: dann per Benachrichtigung.
        val info = windows[id] ?: return
        val pi = PendingIntent.getActivity(context, id, intent(id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, LinuxService.CHANNEL_WINDOWS)
            .setSmallIcon(R.drawable.ic_kitty)
            .setContentTitle(info.title.ifEmpty { info.appId.ifEmpty { tr("Linux window") } })
            .setContentText(tr("New Linux window, tap to open"))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(NOTIFY_BASE + id, n)
    }

    companion object {
        private const val NOTIFY_BASE = 1000
    }
}
