package art.faeartz.kittylauncher.owl

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import art.faeartz.kittylauncher.apps.Dots
import org.json.JSONObject

/**
 * Android zeigt fremde Musik nur Apps mit Benachrichtigungszugriff. Dieser Dienst ist dafür der Ausweis. Sind die Punkte
 * an den Icons eingeschaltet, sieht er nach, welche Apps eine Benachrichtigung haben ([Dots]), sonst tut er nichts.
 */
class MediaAccess : NotificationListenerService() {
    private val app get() = application as art.faeartz.kittylauncher.KittyApp

    override fun onListenerConnected() { connected = this; read() }
    override fun onListenerDisconnected() { connected = null; Dots.clear() }
    override fun onNotificationPosted(n: StatusBarNotification?) = soon()
    override fun onNotificationRemoved(n: StatusBarNotification?) = soon()
    override fun onNotificationRankingUpdate(r: RankingMap?) = soon()
    override fun onDestroy() { connected = null; main.removeCallbacksAndMessages(null); super.onDestroy() }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** Downloads melden sich mehrmals pro Sekunde, einmal nachsehen reicht. */
    private fun soon() {
        if (!app.prefs.dots || main.hasMessages(0)) return
        main.sendMessageDelayed(android.os.Message.obtain(main, ::read).also { it.what = 0 }, 300)
    }

    private fun read() { if (app.prefs.dots) Dots.read(this, app.apps::userId) else Dots.clear() }

    companion object {
        @android.annotation.SuppressLint("StaticFieldLeak") private var connected: MediaAccess? = null
        /** Nach dem Umschalten in den Einstellungen. */
        fun refresh() { connected?.read() ?: Dots.clear() }
    }
}

/** `android.media`: was auf dem Handy gerade läuft, samt Cover, und die Knöpfe dazu. */
object Media {
    private fun me(c: Context) = ComponentName(c, MediaAccess::class.java)

    fun allowed(c: Context): Boolean = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it) == me(c) }

    fun askAccess(c: Context) {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me(c).flattenToString())
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        for (i in if (Build.VERSION.SDK_INT >= 30) listOf(detail, list) else listOf(list)) {
            if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    /** Was spielt, sonst was zuletzt lief. */
    private fun controller(c: Context): MediaController? {
        if (!allowed(c)) return null
        val all = runCatching { c.getSystemService(MediaSessionManager::class.java).getActiveSessions(me(c)) }.getOrDefault(emptyList())
        return all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull { it.metadata != null }
    }

    private var song = ""
    private var songSince = 0L
    private var artId: String? = null
    private var art: ImageBitmap? = null

    fun art(id: String): ImageBitmap? = synchronized(this) { art.takeIf { id == artId } }

    fun state(c: Context): JSONObject {
        val out = JSONObject().put("available", allowed(c)).put("playing", false)
        val m = controller(c) ?: return out
        val meta = m.metadata
        val s = m.playbackState
        val playing = s?.state == PlaybackState.STATE_PLAYING
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { k -> meta?.getText(k)?.toString()?.ifBlank { null } }
        val title = text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val album = text(MediaMetadata.METADATA_KEY_ALBUM)
        val position = s?.let { it.position + if (playing) ((SystemClock.elapsedRealtime() - it.lastPositionUpdateTime) * it.playbackSpeed).toLong() else 0 }
        val app = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(m.packageName, 0)).toString() } }.getOrDefault(m.packageName)
        return out.put("playing", playing).put("title", title).put("artist", artist).put("album", album).put("app", app).put("package", m.packageName)
            .put("position", position?.let { maxOf(0, it) / 1000.0 })
            .put("duration", (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0).takeIf { it > 0 }?.let { it / 1000.0 })
            .put("canSeek", ((s?.actions ?: 0) and PlaybackState.ACTION_SEEK_TO) != 0L)
            .put("speed", s?.playbackSpeed?.toDouble())
            .put("art", artFor("${m.packageName}\n$title\n$artist\n$album", meta))
    }

    /** Das Cover kommt oft erst kurz nach dem Titel; danach bleibt es für den Song, ohne es dauernd neu zu holen. */
    private fun artFor(key: String, meta: MediaMetadata?): String? = synchronized(this) {
        val now = SystemClock.elapsedRealtime()
        if (key != song) { song = key; songSince = now; artId = null; art = null }
        if (artId != null && now - songSince > 6000) return artId
        val b = listOf(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            .firstNotNullOfOrNull { k -> runCatching { meta?.getBitmap(k) }.getOrNull() }
        // Titel und Bild kommen oft nacheinander: direkt nach dem Wechsel hängt noch das alte Cover am neuen Titel
        if (b == null) { artId = null; art = null; return null }
        val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        val side = maxOf(soft.width, soft.height)
        val small = if (side > OwlImages.MAX_SIDE) Bitmap.createScaledBitmap(soft, soft.width * OwlImages.MAX_SIDE / side, soft.height * OwlImages.MAX_SIDE / side, true) else soft
        // Android reicht jedes Mal eine neue Kopie; am Inhalt erkennen, ob es noch dasselbe Bild ist
        val px = IntArray(256).also { Bitmap.createScaledBitmap(small, 16, 16, true).getPixels(it, 0, 16, 0, 0, 16, 16) }
        val id = "art:${px.contentHashCode()}-${key.hashCode()}"
        if (id != artId) { artId = id; art = small.asImageBitmap() }
        return id
    }

    fun control(c: Context, what: String, value: Double?) {
        if (!allowed(c)) return askAccess(c)
        val m = controller(c) ?: return
        val t = m.transportControls
        when (what) {
            "toggle" -> if (m.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
            "play" -> t.play()
            "pause" -> t.pause()
            "next" -> t.skipToNext()
            "previous" -> t.skipToPrevious()
            "seek" -> value?.let { t.seekTo((it * 1000).toLong().coerceAtLeast(0)) }
            "speed" -> value?.let { t.setPlaybackSpeed(it.toFloat().coerceIn(0.25f, 4f)) }
            "open" -> c.packageManager.getLaunchIntentForPackage(m.packageName)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
