package art.faeartz.kittylauncher.owl

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import art.faeartz.kittylauncher.apps.appInfo
import art.faeartz.kittylauncher.apps.openAndroid
import art.faeartz.kittylauncher.apps.openElsewhere
import art.faeartz.kittylauncher.KittyApp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** `android.calendar`: die Termine der nächsten 14 Tage. Nur lesen, und erst nach der Android-Erlaubnis. */
object PhoneCalendar {
    fun granted(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * Ganztägige Termine speichert Android als Mitternacht in UTC. Hier werden sie Mitternacht am Ort, sonst stünden
     * sie westlich von Greenwich am Vortag.
     */
    fun local(ms: Long, allDay: Boolean, zone: ZoneId): Double =
        if (!allDay) ms / 1000.0 else Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toEpochSecond().toDouble()

    fun state(c: Context): JSONObject {
        val events = JSONArray()
        val out = JSONObject().put("granted", granted(c)).put("events", events)
        if (!granted(c)) return out
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val from = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, from + 14 * 86_400_000L) }.build()
        val cols = arrayOf(CalendarContract.Instances._ID, CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_DISPLAY_NAME, CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.EVENT_LOCATION)
        val list = ArrayList<JSONObject>()
        val shown = "${CalendarContract.Instances.VISIBLE} = 1 AND ifnull(${CalendarContract.Instances.STATUS}, 1) != ${CalendarContract.Events.STATUS_CANCELED}" +
            " AND ifnull(${CalendarContract.Instances.SELF_ATTENDEE_STATUS}, 0) != ${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}"
        c.contentResolver.query(uri, cols, shown, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { q ->
            while (q.moveToNext() && list.size < 100) {
                val allDay = q.getInt(5) == 1
                val end = local(q.getLong(4), allDay, zone)
                if (end * 1000 <= now) continue
                list += JSONObject().put("id", "${q.getLong(1)}@${q.getLong(3)}").put("eventId", q.getLong(1)).put("title", q.getString(2).orEmpty().trim())
                    .put("start", local(q.getLong(3), allDay, zone)).put("end", end).put("allDay", allDay).put("calendar", q.getString(6).orEmpty())
                    .put("color", "#%06x".format(q.getInt(7) and 0xffffff)).put("location", q.getString(8).orEmpty().trim())
            }
        }
        list.sortedBy { it.getDouble("start") }.forEach { events.put(it) }
        return out
    }

    /** Androids Dialog; zeigt Android ihn nicht mehr, die App-Seite in den Einstellungen. */
    fun ask(c: Context) {
        if (granted(c)) return
        val a = (c.applicationContext as KittyApp).wayland.foreground?.get() ?: return
        val sp = c.getSharedPreferences("owl-asked", Context.MODE_PRIVATE)
        if (sp.getBoolean("calendar", false) && !a.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
            a.openAndroid(a.appInfo())
        } else {
            sp.edit().putBoolean("calendar", true).apply()
            ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.READ_CALENDAR), 71)
        }
    }

    /** Ein Termin (oder seine `id`), sonst heute. */
    fun open(c: Context, event: Any?) {
        val id = ((event as? JSONObject)?.optString("id") ?: event as? String).orEmpty()
        val start = id.substringAfter('@', "").toLongOrNull()
        val eventId = id.substringBefore('@').toLongOrNull()
        val i = if (start != null && eventId != null) Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        else Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").also { ContentUris.appendId(it, System.currentTimeMillis()) }.build())
        c.openElsewhere(i)
    }
}
