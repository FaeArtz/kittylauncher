package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import androidx.core.app.NotificationCompat
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.R
import art.faeartz.kittylauncher.owl.WidgetStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.time.ZoneId

/** Der Stand der Katzen in files/cats.json, gemeinsam für alle Kacheln, die Ansicht und die Erinnerungen. */
class Cats(private val context: Context) {
    private val file = AtomicFile(File(context.filesDir, "cats.json"))
    private val _state = MutableStateFlow(load())
    val state: StateFlow<CatsState> = _state
    private val reminders = CatReminders(context, this)
    val share = CatShare(context, this)

    private fun load(): CatsState {
        if (file.baseFile.exists()) {
            return try {
                CatsState.from(JSONObject(file.readFully().decodeToString()))
            } catch (e: Exception) {
                // Nicht überschreiben, was man vielleicht noch retten kann
                Log.e("cats", "cats.json unreadable, moved to cats.broken.json", e)
                file.baseFile.renameTo(File(context.filesDir, "cats.broken.json"))
                CatsState()
            }
        }
        // Erster Start nach dem alten OWL-Widget: Katzen und letzte Fütterungen übernehmen
        val store = WidgetStore(context)
        val old = store.placements.filter { it.widget == OLD_WIDGET }
        if (old.isEmpty()) return CatsState()
        val fed = HashMap<String, Double>()
        for (p in old) store.restore(p.instance).optJSONObject("fed")?.let { o ->
            o.keys().forEach { k -> o.optDouble(k).takeIf { !it.isNaN() }?.let { fed[k] = maxOf(it, fed[k] ?: 0.0) } }
        }
        return CatsState.fromOldWidget(fed).also(::write)
    }

    private fun write(s: CatsState) {
        val out = file.startWrite()
        try {
            out.write(s.json().toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Log.e("cats", "saving failed", e)
        }
    }

    /** Ändern und speichern, ohne die Erinnerungen neu zu stellen (die benutzen das selbst). */
    @Synchronized internal fun edit(f: (CatsState) -> CatsState) {
        val old = _state.value
        val next = f(old).let { if (it.stamps === old.stamps) Shared.stamp(old, it, System.currentTimeMillis()) else it }
        if (next == old) return
        write(next)
        _state.value = next
    }

    fun update(f: (CatsState) -> CatsState) {
        edit(f)
        sync()
        share.soon()
    }

    /** Einträge machen; die IDs sind fürs Rückgängigmachen. */
    fun log(kind: Care, cats: List<String?>, value: Double? = null, at: Long = System.currentTimeMillis()): List<String> {
        var ids = emptyList<String>()
        update { s -> CatLogic.log(s.pruned(at), kind, cats, at, value, share.account?.name).also { ids = it.second }.first }
        return ids
    }

    fun remove(ids: Collection<String>) = update { s -> s.copy(entries = s.entries.filter { it.id !in ids }) }

    fun sync() = reminders.sync()

    companion object {
        const val WIDGET = "native:cats"
        const val OLD_WIDGET = "asset:katzen.owl"
    }
}

/** Eine Benachrichtigung je Art ("Lillith und Mia haben hunger") und ein Wecker für die nächste. */
class CatReminders(private val context: Context, private val cats: Cats) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val am = context.getSystemService(AlarmManager::class.java)

    @Synchronized fun sync() {
        val s = cats.state.value
        val wake = PendingIntent.getBroadcast(context, 0, Intent(context, CatReceiver::class.java).setAction(CatReceiver.WAKE), FLAGS)
        if (!s.remind) {
            am.cancel(wake)
            Care.entries.forEach { nm.cancel(TAG, it.ordinal) }
            return
        }
        val now = System.currentTimeMillis()
        val tasks = CatLogic.tasks(s, now, ZoneId.systemDefault())
        val open = tasks.filter { it.notifyAt <= now }
        // Ohne Erlaubnis nichts als gemeldet abhaken: sobald sie da ist, kommt es
        if (nm.areNotificationsEnabled()) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Cats"), NotificationManager.IMPORTANCE_DEFAULT))
            val fresh = open.filter { s.notified[it.key] != it.notifyAt }
            val showing = nm.activeNotifications.filter { it.tag == TAG }.map { it.id }
            for (kind in Care.entries) {
                val mine = open.filter { it.kind == kind }
                when {
                    mine.isEmpty() -> nm.cancel(TAG, kind.ordinal)
                    fresh.any { it.kind == kind } -> nm.notify(TAG, kind.ordinal, build(s, kind, mine, quiet = false))
                    // Weggewischt bleibt weg; steht sie noch da, stimmt sie danach wieder
                    kind.ordinal in showing -> nm.notify(TAG, kind.ordinal, build(s, kind, mine, quiet = true))
                }
            }
            cats.edit { it.copy(notified = open.associate { t -> t.key to t.notifyAt }) }
        }
        val next = tasks.map { it.notifyAt }.filter { it > now }.minOrNull()
        // Ungenaue Wecker dürfen bei 8 Stunden Vorlauf bis zu einer Stunde zu spät kommen, darum exakt, wo es geht
        when {
            next == null -> am.cancel(wake)
            Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms() -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, wake)
            else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, wake)
        }
    }

    private fun build(s: CatsState, kind: Care, tasks: List<Task>, quiet: Boolean): Notification {
        val zone = ZoneId.systemDefault()
        val affected = tasks.mapNotNull { t -> s.cats.firstOrNull { it.id == t.cat } }
        val names = affected.map { it.name }.let { if (it.size < 2) it.joinToString() else it.dropLast(1).joinToString() + tr(" and ") + it.last() }
        val many = affected.size > 1
        val title = when (kind) {
            Care.FOOD -> if (many) tr("{} are hungry", names) else tr("{} is hungry", names)
            Care.MEDS -> tr("medication for {}", names)
            Care.VET -> tr("vet tomorrow: {}", names)
            Care.LITTER -> tr("time to clean the litter box")
            Care.WEIGHT -> tr("weigh: {}", names)
        }
        val text = when (kind) {
            Care.VET -> affected.mapNotNull { c -> c.vetAt?.let { "${c.name} ${CatLogic.date(it, zone)}" } }.joinToString("\n")
            else -> tasks.joinToString("\n") { t ->
                val last = s.last(kind, t.cat)?.at?.let { tr("last {}", CatLogic.ago(it, System.currentTimeMillis())) } ?: tr("no entry yet")
                listOfNotNull(affected.firstOrNull { it.id == t.cat }?.name, last).joinToString(": ")
            }
        }
        val open = PendingIntent.getActivity(context, 100 + kind.ordinal,
            CatsActivity.intent(context, affected.singleOrNull()?.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)
        fun action(name: String, code: Int) = PendingIntent.getBroadcast(context, code + kind.ordinal,
            Intent(context, CatReceiver::class.java).setAction(name).putExtra(CatReceiver.KIND, kind.id)
                .putExtra(CatReceiver.CATS, tasks.map { it.cat.orEmpty() }.toTypedArray()), FLAGS)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_kitty)
            .setContentTitle(title).setContentText(text.replace("\n", ", "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(quiet).setSilent(quiet)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .apply {
                if (kind != Care.VET) addAction(0, if (many) tr("all {}", kind.done) else kind.done, action(CatReceiver.DONE, 200))
                addAction(0, tr("in 1 h"), action(CatReceiver.LATER, 300))
            }
            .build()
    }

    private companion object {
        const val CHANNEL = "cats"
        const val TAG = "cats"
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

/** Wecker, Knöpfe der Benachrichtigung und Neustart/Update/Zeitzone (dann sind Wecker weg oder falsch). */
class CatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cats = (context.applicationContext as KittyApp).cats
        val kind = intent.getStringExtra(KIND)?.let(Care::of)
        val ids = intent.getStringArrayExtra(CATS).orEmpty().map { it.ifEmpty { null } }
        when (intent.action) {
            DONE -> if (kind != null) cats.log(kind, ids)
            LATER -> if (kind != null) {
                val until = System.currentTimeMillis() + 3_600_000
                cats.update { s -> s.copy(snoozed = s.snoozed + ids.associate { Task.key(kind, it) to until }) }
            }
            else -> {
                // Vielleicht hat das andere Handy schon gefüttert: erst abgleichen, dann erinnern
                val pending = goAsync()
                // Ein Neustart räumt alle Benachrichtigungen weg: was noch ansteht, neu zeigen
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) cats.edit { it.copy(notified = emptyMap()) }
                cats.share.scope.launch {
                    try { withTimeoutOrNull(8_000) { cats.share.sync() } } finally { runCatching { cats.sync() }; pending.finish() }
                }
            }
        }
    }

    companion object {
        const val WAKE = "art.faeartz.kittylauncher.cats.WAKE"
        const val DONE = "art.faeartz.kittylauncher.cats.DONE"
        const val LATER = "art.faeartz.kittylauncher.cats.LATER"
        const val KIND = "kind"
        const val CATS = "cats"
    }
}
