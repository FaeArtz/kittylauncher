package art.faeartz.kittylauncher.purr

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import art.faeartz.kittylauncher.HomeActivity
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** Die Befehle hinter `purr`. Nur, was der Mensch pro Bereich freigegeben hat; gefragt wird hier nie. */
class PurrCommands(private val app: KittyApp, private val bridge: PurrBridge) {
    private val ctx: Context get() = app
    private val prefs get() = app.purrPrefs
    private val folders by lazy { PurrFolders(app.contentResolver) { prefs.folders } }
    private val notifyIds = AtomicInteger(1000)

    suspend fun run(cmd: String, args: List<String>, inDir: File, outDir: File): Reply {
        when (cmd) {
            "help", "--help", "-h" -> return Reply.Ok(Purr.usage(prefs.areas).trimEnd())
            "version" -> return version()
            // Ohne Bereich: es zeigt dem Menschen nur etwas zum Entscheiden
            "widget" -> return widget(inDir)
        }
        val area = Area.of(cmd) ?: return Reply.Usage("unknown command '$cmd'\n\n" + Purr.usage(prefs.areas))
        if (!prefs.allowed(area)) return Reply.Denied("area ${area.label} is off: kittylauncher → settings → purr")
        permissionFor(cmd)?.let { p ->
            if (ContextCompat.checkSelfPermission(ctx, p) != PackageManager.PERMISSION_GRANTED)
                return Reply.Denied("android permission missing (${p.substringAfterLast('.')}): kittylauncher → settings → purr → ${area.label}")
        }
        return when (cmd) {
            "battery" -> battery()
            "notify" -> notify(args)
            "share" -> share(inDir)
            "open" -> open(args, inDir)
            "clipboard" -> clipboard(args)
            "folders" -> Reply.Ok(Json.enc(prefs.folders.keys.map { mapOf("name" to it) }))
            "ls" -> ls(args)
            "get" -> get(args, outDir)
            "put" -> put(args, inDir)
            "pick" -> pick(outDir)
            "location" -> location()
            "steps" -> steps()
            "environment" -> environment()
            "calendar" -> calendar(args)
            "contacts" -> contacts(args)
            "screen" -> app.screen.run(args, outDir)
            else -> Reply.Usage("unknown command '$cmd'")
        }
    }

    /** Android-Erlaubnis, ohne die der Befehl nicht geht (der Bereichsschalter fragt sie beim Einschalten an). */
    private fun permissionFor(cmd: String): String? = when (cmd) {
        "notify" -> if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
        "location" -> Manifest.permission.ACCESS_COARSE_LOCATION
        "steps" -> Manifest.permission.ACTIVITY_RECOGNITION
        "calendar" -> Manifest.permission.READ_CALENDAR
        "contacts" -> Manifest.permission.READ_CONTACTS
        else -> null
    }

    private fun version(): Reply {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        return Reply.Ok(Json.enc(mapOf(
            "launcher" to "kittylauncher", "version" to v,
            "areas" to Area.entries.associate { it.label to prefs.allowed(it) },
            "commands" to Area.entries.flatMap { it.commands } + listOf("help", "version"),
        )))
    }

    /** Teilen, öffnen, Dateiauswahl, Zwischenablage lesen: Android erlaubt das nur, solange wir vorne sind. */
    private fun foreground(): Activity? = app.wayland.foreground?.get()
    private val notInFront = Reply.NotNow("only works while kittylauncher is in front (terminal or a linux window open)")

    // ---------- basis ----------

    private fun battery(): Reply {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return Reply.None("no battery status")
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val pm = ctx.getSystemService(PowerManager::class.java)
        return Reply.Ok(Json.enc(mapOf(
            "level" to if (level >= 0 && scale > 0) level * 100 / scale else null,
            "charging" to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL),
            "status" to when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
                BatteryManager.BATTERY_STATUS_FULL -> "full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not charging"
                else -> "unknown"
            },
            "plugged" to when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "ac"
                BatteryManager.BATTERY_PLUGGED_USB -> "usb"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                0 -> null
                else -> "other"
            },
            "saver" to pm?.isPowerSaveMode,
            "temp" to i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.let { it / 10.0 },
            "voltage" to i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 }?.let { it / 1000.0 },
            "health" to when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
                BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over voltage"
                else -> "unknown"
            },
            "technology" to i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
            "cycles" to if (Build.VERSION.SDK_INT >= 34) i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 } else null,
        )))
    }

    private fun notify(args: List<String>): Reply {
        val title = args.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return Reply.Usage("usage: purr notify <title> [text]")
        val text = args.drop(1).joinToString(" ")
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Messages from Linux (purr)", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_kitty)
            .setContentTitle(title)
            .apply { if (text.isNotEmpty()) setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)) }
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(notifyIds.incrementAndGet(), n)
        return Reply.Ok()
    }

    /** Dateien aus dem Austauschordner für andere Apps freigeben (FileProvider, nur lesen). */
    private fun provide(inDir: File): List<Uri> {
        val files = inDir.listFiles()?.filter { it.isFile }.orEmpty()
        if (files.isEmpty()) return emptyList()
        val shared = bridge.sharedDir(inDir.name.removeSuffix(".in"))
        return files.map { f ->
            val dest = File(shared, f.name)
            f.copyTo(dest, overwrite = true)
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.purr", dest)
        }
    }

    private suspend fun share(inDir: File): Reply {
        val act = foreground() ?: return notInFront
        if (inDir.listFiles()?.any { it.isDirectory } == true) return Reply.Usage("purr share: files only, no folders")
        val uris = provide(inDir).ifEmpty { return Reply.Usage("usage: purr share <file>...") }
        val mime = uris.map { PurrFolders.mimeOf(it.lastPathSegment.orEmpty()) }.distinct().singleOrNull() ?: "*/*"
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = mime
        send.clipData = ClipData.newUri(ctx.contentResolver, "purr", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        onMain { act.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        return Reply.Ok()
    }

    private suspend fun open(args: List<String>, inDir: File): Reply {
        val act = foreground() ?: return notInFront
        val view = when (args.getOrNull(0)) {
            "url" -> {
                val u = Uri.parse(args.getOrNull(1).orEmpty())
                if (u.scheme.isNullOrEmpty()) return Reply.Usage("purr open: neither a file nor a url: ${args.getOrNull(1)}")
                Intent(Intent.ACTION_VIEW, u)
            }
            "file" -> {
                if (inDir.listFiles()?.any { it.isDirectory } == true) return Reply.Usage("purr open: files only, no folders")
                val u = provide(inDir).singleOrNull() ?: return Reply.Usage("usage: purr open <url|file>")
                Intent(Intent.ACTION_VIEW).setDataAndType(u, PurrFolders.mimeOf(u.lastPathSegment.orEmpty()))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            else -> return Reply.Usage("usage: purr open <url|file>")
        }
        val ok = onMain { runCatching { act.startActivity(view) }.isSuccess }
        return if (ok) Reply.Ok() else Reply.None("no app can open this")
    }

    private suspend fun clipboard(args: List<String>): Reply {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        return when (args.getOrNull(0)) {
            null -> {
                if (foreground() == null) return notInFront
                val text = onMain { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString() }
                if (text == null) Reply.None("the clipboard is empty") else Reply.Ok(text)
            }
            "set" -> {
                val text = args.drop(1).joinToString(" ")
                onMain { cm.setPrimaryClip(ClipData.newPlainText("linux", text)) }
                Reply.Ok()
            }
            else -> Reply.Usage("usage: purr clipboard | purr clipboard set <text>")
        }
    }

    // ---------- dateien ----------

    private fun ls(args: List<String>): Reply {
        val path = args.getOrNull(0)
        if (path == null || Purr.splitPath(path)?.isEmpty() == true)
            return Reply.Ok(Json.enc(prefs.folders.keys.map { mapOf("name" to it, "dir" to true) }))
        val e = folders.find(path) ?: return Reply.None("no such path: $path (shared: ${prefs.folders.keys.joinToString().ifEmpty { "nothing" }})")
        val list = if (e.dir) folders.children(e) else listOf(e)
        return Reply.Ok(Json.enc(list.map {
            mapOf("name" to it.name, "dir" to it.dir, "size" to if (it.dir) null else it.size,
                "modified" to it.modified.takeIf { m -> m > 0 }?.let { m -> Instant.ofEpochMilli(m).toString() })
        }))
    }

    private fun get(args: List<String>, outDir: File): Reply {
        if (args.isEmpty()) return Reply.Usage("usage: purr get <folder/path>... <dest>")
        outDir.mkdirs()
        for (p in args) {
            val e = folders.find(p) ?: return Reply.None("no such path: $p")
            folders.copyOut(e, File(outDir, PurrFolders.safe(e.name)))
        }
        return Reply.Ok()
    }

    private suspend fun widget(inDir: File): Reply {
        val f = inDir.listFiles()?.singleOrNull { it.isFile && it.extension == "owl" } ?: return Reply.Usage("usage: purr widget <file.owl>")
        if (f.length() > art.faeartz.kittylauncher.owl.Drafts.MAX) return Reply.Error("${f.name} is too big (${art.faeartz.kittylauncher.owl.Drafts.MAX shr 10} KB at most)")
        val problem = withContext(Dispatchers.IO) { app.widgets.drafts.offer(f.name, f.readText()) }
        return if (problem != null) Reply.Error("${f.name}: $problem") else Reply.Ok("ok. the preview is waiting on the home screen, the user decides there")
    }

    private fun put(args: List<String>, inDir: File): Reply {
        val dest = args.getOrNull(0) ?: return Reply.Usage("usage: purr put <file>... <folder[/path]>")
        val parts = Purr.splitPath(dest) ?: return Reply.Usage("purr put: \"..\" is not allowed in the destination")
        if (parts.isEmpty() || parts[0] !in prefs.folders) return Reply.None("not a shared folder: ${parts.firstOrNull() ?: dest} (shared: ${prefs.folders.keys.joinToString().ifEmpty { "nothing" }})")
        val (target, path) = folders.ensureDir(dest) ?: return Reply.Error("destination is not a folder: $dest")
        val written = inDir.listFiles().orEmpty().sortedBy { it.name }.flatMap { folders.copyIn(it, target) }
        return Reply.Ok(written.joinToString("\n") { "$path/$it" })
    }

    private suspend fun pick(outDir: File): Reply {
        val act = foreground() ?: return notInFront
        outDir.mkdirs()
        val done = CompletableDeferred<Reply>()
        val key = PurrPickActivity.register(outDir, done)
        onMain { act.startActivity(Intent(act, PurrPickActivity::class.java).putExtra(PurrPickActivity.EXTRA_KEY, key)) }
        return done.await()
    }

    // ---------- standort, sensoren ----------

    @Suppress("MissingPermission")
    private suspend fun location(): Reply {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return Reply.None("no location service")
        if (!lm.isLocationEnabled) return Reply.None("location is off on the phone")
        val providers = Purr.locationProviders(Build.VERSION.SDK_INT).filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return Reply.None("only gps is on, but the approximate location needs network location (android: location → accuracy)")
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        val fresh = last?.takeIf { System.currentTimeMillis() - it.time < 2 * 60_000 }
        val loc = fresh ?: withTimeoutOrNull(20_000) { current(lm, providers.first()) } ?: last
            ?: return Reply.None("no location yet")
        return Reply.Ok(Json.enc(mapOf(
            "lat" to loc.latitude, "lon" to loc.longitude,
            "accuracy" to if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
            "time" to Instant.ofEpochMilli(loc.time).toString(), "provider" to loc.provider,
        )))
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private suspend fun current(lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { k ->
        if (Build.VERSION.SDK_INT >= 30) {
            val cancel = android.os.CancellationSignal()
            k.invokeOnCancellation { cancel.cancel() }
            lm.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(ctx)) { k.resume(it) }
        } else {
            // Kein Lambda: auf Android 10 haben die anderen Methoden noch keinen Standard, ein Aufruf wäre ein Absturz
            val l = object : android.location.LocationListener {
                override fun onLocationChanged(loc: Location) { if (k.isActive) k.resume(loc) }
                override fun onProviderDisabled(p: String) { if (k.isActive) k.resume(null) }
                override fun onProviderEnabled(p: String) {}
                @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, x: android.os.Bundle?) {}
            }
            k.invokeOnCancellation { lm.removeUpdates(l) }
            lm.requestSingleUpdate(provider, l, Looper.getMainLooper())
        }
    }

    /** Ein Messwert eines Sensors, null ohne Sensor oder ohne Antwort. */
    private suspend fun read(type: Int, timeoutMs: Long = 3000): FloatArray? {
        val sm = ctx.getSystemService(SensorManager::class.java) ?: return null
        val sensor = sm.getDefaultSensor(type) ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { k ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        sm.unregisterListener(this)
                        if (k.isActive) k.resume(e.values.clone())
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }
                k.invokeOnCancellation { sm.unregisterListener(l) }
                sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL, Handler(Looper.getMainLooper()))
            }
        }
    }

    private suspend fun steps(): Reply {
        val v = read(Sensor.TYPE_STEP_COUNTER, 5000)?.firstOrNull() ?: return Reply.None("no step counter (or it does not answer)")
        val (base, since) = prefs.stepsBase(LocalDate.now().toString(), v)
        return Reply.Ok(Json.enc(mapOf("today" to (v - base).toLong(), "since" to since, "sinceBoot" to v.toLong())))
    }

    private suspend fun environment(): Reply {
        val p = read(Sensor.TYPE_PRESSURE)?.firstOrNull()
        val light = read(Sensor.TYPE_LIGHT)?.firstOrNull()
        val temp = read(Sensor.TYPE_AMBIENT_TEMPERATURE)?.firstOrNull()
        val hum = read(Sensor.TYPE_RELATIVE_HUMIDITY)?.firstOrNull()
        return Reply.Ok(Json.enc(mapOf(
            "pressure" to p?.let { round1(it) },
            "altitude" to p?.let { round1(SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, it)) },
            "light" to light?.let { round1(it) }, "temp" to temp?.let { round1(it) }, "humidity" to hum?.let { round1(it) },
        )))
    }

    private fun round1(f: Float) = Math.round(f * 10) / 10.0

    // ---------- kalender, kontakte ----------

    private fun calendar(args: List<String>): Reply {
        val days = (args.getOrNull(0) ?: "7").toIntOrNull()?.takeIf { it in 1..366 } ?: return Reply.Usage("usage: purr calendar [days 1-366]")
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now)
            android.content.ContentUris.appendId(it, now + days * 86_400_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val zone = ZoneId.systemDefault()
        val out = ArrayList<Map<String, Any?>>()
        ctx.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val allDay = c.getInt(4) == 1
                // Ganztägige Termine speichert Android in UTC; als Datum ausgeben, sonst rutschen sie einen Tag
                fun t(ms: Long): String = if (allDay) Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
                else DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(ms).atZone(zone).withNano(0))
                out += mapOf(
                    "eventId" to c.getLong(0), "title" to c.getString(1), "start" to t(c.getLong(2)), "end" to t(c.getLong(3)),
                    "allDay" to allDay, "calendar" to c.getString(5), "location" to c.getString(6)?.takeIf { it.isNotBlank() },
                )
            }
        }
        return Reply.Ok(Json.enc(out))
    }

    private fun contacts(args: List<String>): Reply {
        val q = args.joinToString(" ").trim()
        val uri = if (q.isEmpty()) ContactsContract.Contacts.CONTENT_URI
        else Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q))
        val people = ArrayList<Pair<Long, String>>()
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            null, null, "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} ASC")?.use { c ->
            while (c.moveToNext() && people.size <= MAX_CONTACTS) people += c.getLong(0) to (c.getString(1) ?: "")
        }
        fun values(content: Uri, idCol: String, col: String, id: Long): List<String> {
            val out = ArrayList<String>()
            ctx.contentResolver.query(content, arrayOf(col), "$idCol = ?", arrayOf(id.toString()), null)?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out += it }
            }
            return out.distinct()
        }
        val list = people.take(MAX_CONTACTS).map { (id, name) ->
            mapOf(
                "name" to name,
                "phones" to values(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER, id),
                "emails" to values(ContactsContract.CommonDataKinds.Email.CONTENT_URI, ContactsContract.CommonDataKinds.Email.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Email.ADDRESS, id),
            )
        }
        return if (list.isEmpty() && q.isNotEmpty()) Reply.None("no contact for \"$q\"") else Reply.Ok(Json.enc(list),
            if (people.size > MAX_CONTACTS) "only the first $MAX_CONTACTS, there are more: purr contacts <search>" else "")
    }

    private suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main) { block() }

    companion object {
        const val CHANNEL = "purr"
        private const val MAX_CONTACTS = 50
    }
}
