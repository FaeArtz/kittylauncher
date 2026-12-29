package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.ui.UI_LOCALE
import java.time.Instant
import java.time.ZoneId

/** Etwas, das ansteht. [notifyAt] = [due], verschoben durch "später" und Ruhezeit. */
data class Task(val kind: Care, val cat: String?, val due: Long, val notifyAt: Long) {
    val key: String get() = key(kind, cat)
    companion object { fun key(kind: Care, cat: String?) = "${kind.id}:${cat.orEmpty()}" }
}

/** Reine Rechnung ohne Android: wann ist was dran, wie geht es der Katze, wann wird erinnert. */
object CatLogic {
    private const val HOUR = 3_600_000L

    /**
     * Wann [plan] nach dem letzten Eintrag wieder dran ist; in der Vergangenheit = überfällig, null = kein Plan
     * oder (bei Stunden) noch kein Eintrag.
     *
     * Feste Zeiten: ein Eintrag zählt für eine Zeit, wenn er höchstens 2 Stunden davor lag (bei eng
     * liegenden Zeiten höchstens den halben Abstand). Verpasste Zeiten verfallen mit der nächsten.
     */
    fun due(plan: Plan, last: Long?, now: Long, zone: ZoneId): Long? = when (plan.mode) {
        Mode.OFF -> null
        Mode.HOURS -> last?.let { it + plan.hours * HOUR }
        Mode.TIMES -> if (plan.times.isEmpty()) null else {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val slots = (-2L..2L).flatMap { d -> plan.times.sorted().map { today.plusDays(d).atTime(it / 60, it % 60).atZone(zone).toInstant().toEpochMilli() } }
            val current = slots.indexOfLast { it <= now }
            // Noch kein Eintrag: die laufende Zeit ist offen, wenn es den Plan da schon gab. Sonst wäre im Moment des
            // Weckers immer schon die nächste dran, und es käme nie eine Erinnerung.
            if (last == null) slots[if (slots[current] > plan.since) current else current + 1]
            else (current..slots.lastIndex).firstOrNull { i -> last < slots[i] - minOf(2 * HOUR, (slots[i] - slots[i - 1]) / 2) }?.let { slots[it] }
        }
    }

    fun foodDue(s: CatsState, cat: Cat, now: Long, zone: ZoneId) = due(cat.food, s.last(Care.FOOD, cat.id)?.at, now, zone)
    fun medsDue(s: CatsState, cat: Cat, now: Long, zone: ZoneId) = due(cat.meds, s.last(Care.MEDS, cat.id)?.at, now, zone)
    fun litterDue(s: CatsState, now: Long, zone: ZoneId) = due(s.litter, s.last(Care.LITTER, null)?.at, now, zone)

    fun mood(s: CatsState, cat: Cat, now: Long, zone: ZoneId): Pose {
        if (cat.food.mode == Mode.OFF) return Pose.SLEEP
        val due = foodDue(s, cat, now, zone) ?: return Pose.AWAKE
        return when {
            now >= due -> Pose.HUNGRY
            due - now <= HOUR -> Pose.AWAKE
            else -> Pose.SLEEP
        }
    }

    /** Fällt [t] in die Ruhezeit, dann ihr Ende, sonst [t]. */
    fun afterQuiet(t: Long, from: Int, to: Int, zone: ZoneId): Long {
        if (from == to) return t
        val z = Instant.ofEpochMilli(t).atZone(zone)
        val min = z.hour * 60 + z.minute
        val inside = if (from < to) min in from until to else min >= from || min < to
        if (!inside) return t
        val day = if (min < to) z.toLocalDate() else z.toLocalDate().plusDays(1)
        return day.atTime(to / 60, to % 60).atZone(zone).toInstant().toEpochMilli()
    }

    /** Alles mit Termin, auch Künftiges. Tierarzt: am Vortag um 18 Uhr, bis der Termin vorbei ist. */
    fun tasks(s: CatsState, now: Long, zone: ZoneId): List<Task> = buildList {
        fun put(kind: Care, cat: String?, due: Long?) {
            if (due == null) return
            val start = maxOf(due, s.snoozed[Task.key(kind, cat)] ?: 0)
            add(Task(kind, cat, due, afterQuiet(start, s.quietFrom, s.quietTo, zone)))
        }
        for (c in s.cats) {
            put(Care.FOOD, c.id, foodDue(s, c, now, zone))
            put(Care.MEDS, c.id, medsDue(s, c, now, zone))
            c.vetAt?.takeIf { it > now }?.let { v ->
                put(Care.VET, c.id, Instant.ofEpochMilli(v).atZone(zone).toLocalDate().minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli())
            }
        }
        if (s.cats.isNotEmpty()) put(Care.LITTER, null, litterDue(s, now, zone))
    }

    /** Eintragen; erledigt damit auch "später". Gibt den neuen Stand und die IDs fürs Rückgängigmachen. */
    fun log(s: CatsState, kind: Care, cats: List<String?>, at: Long, value: Double? = null, by: String? = null): Pair<CatsState, List<String>> {
        val fresh = cats.map { Entry.new(kind, it, at, value, by) }
        val keys = cats.map { Task.key(kind, it) }.toSet()
        // Ein vergangener oder heutiger Termin ist mit dem Besuch erledigt, ein späterer bleibt
        val vets = if (kind == Care.VET) cats.toSet() else emptySet()
        val next = s.copy(
            entries = s.entries + fresh, snoozed = s.snoozed - keys, notified = s.notified - keys,
            cats = s.cats.map { c -> if (c.id in vets && c.vetAt != null && c.vetAt < at + 12 * HOUR) c.copy(vetAt = null) else c },
        )
        return next to fresh.map { it.id }
    }

    /** "just now", "12 min", "5 h", "3 days". */
    fun span(ms: Long): String {
        val min = ms / 60_000
        return when {
            min < 1 -> tr("just now")
            min < 60 -> tr("{} min", min)
            min < 48 * 60 -> tr("{} h", min / 60)
            else -> tr("{} days", min / (24 * 60))
        }
    }

    fun ago(at: Long, now: Long): String = if (now - at < 60_000) span(now - at) else if (now - at >= 48 * 60 * 60_000L) tr("{} days ago", (now - at) / (24 * 60 * 60_000L)) else tr("{} ago", span(now - at))

    /** Zweite Zeile unter der Katze. */
    fun foodLine(s: CatsState, cat: Cat, now: Long, zone: ZoneId): String {
        val last = s.last(Care.FOOD, cat.id)?.at
        val due = foodDue(s, cat, now, zone)
        return when {
            cat.food.mode == Mode.TIMES && due != null -> if (now >= due) tr("since {}", clock(due, zone)) else tr("ok until {}", clock(due, zone)).takeIf { last != null } ?: tr("at {}", clock(due, zone))
            last == null -> tr("never yet")
            else -> ago(last, now)
        }
    }

    fun clock(t: Long, zone: ZoneId): String = Instant.ofEpochMilli(t).atZone(zone).let { "%02d:%02d".format(it.hour, it.minute) }
    /** "28 Dec 10:30". */
    fun date(t: Long, zone: ZoneId): String = Instant.ofEpochMilli(t).atZone(zone).format(DATE)
    private val DATE get() = java.time.format.DateTimeFormatter.ofPattern(art.faeartz.kittylauncher.ui.datePattern("d MMM HH:mm"), UI_LOCALE)
    fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
}
