package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Was man eintragen kann. [perCat] = false: gilt für alle (ein Katzenklo gehört nicht einer Katze). */
enum class Care(val id: String, label: String, done: String, val perCat: Boolean = true) {
    FOOD("food", "food", "fed"),
    MEDS("meds", "medication", "medication given"),
    VET("vet", "vet", "vet visit"),
    WEIGHT("weight", "weight", "weighed"),
    LITTER("litter", "litter box", "litter cleaned", perCat = false);
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val doneEnglish = done
    val done: String get() = tr(doneEnglish)

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
}

enum class Mode(val id: String, label: String) {
    OFF("off", "off"), HOURS("hours", "every x hours"), TIMES("times", "fixed times");
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: OFF }
}

/** Wann etwas dran ist. Beide Einstellungen bleiben beim Umschalten erhalten. [times] in Minuten seit Mitternacht. */
data class Plan(val mode: Mode, val hours: Int = 8, val times: List<Int> = listOf(7 * 60, 18 * 60), val since: Long = 0) {
    /** [since]: wann der Plan zuletzt geändert wurde (0 = unbekannt); feste Zeiten davor gelten nicht als verpasst. */
    fun json(): JSONObject = JSONObject().put("mode", mode.id).put("hours", hours).put("times", JSONArray(times)).apply { if (since > 0) put("since", since) }
    companion object {
        fun from(j: JSONObject?, fallback: Plan): Plan = if (j == null) fallback else Plan(
            Mode.of(j.optString("mode")), j.optInt("hours", fallback.hours).coerceIn(1, 24 * 30),
            j.optJSONArray("times")?.let { a -> (0 until a.length()).map { a.getInt(it).coerceIn(0, 1439) }.distinct().sorted() } ?: fallback.times,
            j.optLong("since", 0),
        )
    }
}

/** Farben, Muster und selbst gemalte Pixel (Position → ARGB, 0 = leer) je Haltung. */
data class CatLook(
    val fur: Int, val second: Int, val eyes: Int, val pattern: Pattern,
    val paint: Map<Pose, Map<Int, Int>> = emptyMap(),
    val blinks: Boolean = true,
) {
    fun json(): JSONObject = JSONObject().put("fur", fur).put("second", second).put("eyes", eyes).put("pattern", pattern.id).put("blinks", blinks)
        .put("paint", JSONObject().apply {
            paint.forEach { (pose, px) -> put(pose.id, JSONObject().apply { px.forEach { (i, c) -> put(i.toString(), c) } }) }
        })

    companion object {
        fun from(j: JSONObject) = CatLook(
            j.getInt("fur"), j.getInt("second"), j.getInt("eyes"),
            Pattern.entries.firstOrNull { it.id == j.optString("pattern") } ?: Pattern.PLAIN,
            Pose.entries.mapNotNull { pose ->
                val o = j.optJSONObject("paint")?.optJSONObject(pose.id) ?: return@mapNotNull null
                pose to o.keys().asSequence().associate { it.toInt() to o.getInt(it) }
            }.filter { it.second.isNotEmpty() }.toMap(),
            j.optBoolean("blinks", true),
        )

        /** Startfarben für neue Katzen, der Reihe nach. */
        val PRESETS = listOf(
            CatLook(0xFFB48CFF.toInt(), 0xFF8A63D2.toInt(), 0xFF7FD6E8.toInt(), Pattern.TABBY),
            CatLook(0xFF2C243A.toInt(), 0xFFE6DCF0.toInt(), 0xFFFFC85A.toInt(), Pattern.TUXEDO),
            CatLook(0xFFF5EAE0.toInt(), 0xFFE08C50.toInt(), 0xFF8CDC8C.toInt(), Pattern.PATCHES),
            CatLook(0xFFEBDCCD.toInt(), 0xFF6E504B.toInt(), 0xFF7FB4FF.toInt(), Pattern.POINT),
            CatLook(0xFF787887.toInt(), 0xFF55556A.toInt(), 0xFFFFC85A.toInt(), Pattern.PLAIN),
        )
    }
}

data class Cat(
    val id: String, val name: String, val look: CatLook,
    val food: Plan = Plan(Mode.HOURS),
    val meds: Plan = Plan(Mode.OFF, hours = 24, times = listOf(8 * 60)),
    /** Nächster Tierarzttermin (ms) oder null. */
    val vetAt: Long? = null,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("look", look.json())
        .put("food", food.json()).put("meds", meds.json()).apply { vetAt?.let { put("vetAt", it) } }

    companion object {
        fun from(j: JSONObject): Cat {
            val base = Cat(j.getString("id"), j.getString("name"), CatLook.from(j.getJSONObject("look")))
            return base.copy(
                food = Plan.from(j.optJSONObject("food"), base.food), meds = Plan.from(j.optJSONObject("meds"), base.meds),
                vetAt = if (j.has("vetAt")) j.getLong("vetAt") else null,
            )
        }
    }
}

/** Ein Eintrag im Verlauf. Eigene ID + Zeit, damit sich zwei Handys später zusammenführen lassen. */
data class Entry(val id: String, val kind: Care, val cat: String?, val at: Long, val value: Double? = null,
    /** Wer es eingetragen hat, sobald geteilt wird. */
    val by: String? = null,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("kind", kind.id).put("at", at)
        .apply { cat?.let { put("cat", it) }; value?.let { put("value", it) }; by?.let { put("by", it) } }

    companion object {
        fun new(kind: Care, cat: String?, at: Long, value: Double? = null, by: String? = null) = Entry(UUID.randomUUID().toString(), kind, cat, at, value, by)
        fun from(j: JSONObject): Entry? {
            val kind = Care.of(j.optString("kind")) ?: return null
            return Entry(j.getString("id"), kind, if (j.has("cat")) j.getString("cat") else null, j.getLong("at"), if (j.has("value")) j.getDouble("value") else null,
                if (j.has("by")) j.getString("by").take(60) else null)
        }
    }
}

data class CatsState(
    val cats: List<Cat> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val litter: Plan = Plan(Mode.OFF, hours = 24, times = listOf(19 * 60)),
    val remind: Boolean = false,
    /** Ruhezeit in Minuten seit Mitternacht; gleich = keine. */
    val quietFrom: Int = 22 * 60, val quietTo: Int = 7 * 60,
    /** Aufgabe → bis wann verschoben. */
    val snoozed: Map<String, Long> = emptyMap(),
    /** Aufgabe → für welchen Zeitpunkt schon gemeldet. */
    val notified: Map<String, Long> = emptyMap(),
    /** Angabe → wann zuletzt geändert oder gelöscht, fürs Teilen (siehe [Shared]). */
    val stamps: Map<String, Long> = emptyMap(),
) {
    fun last(kind: Care, cat: String?): Entry? = entries.filter { it.kind == kind && it.cat == cat }.maxByOrNull { it.at }
    fun edit(id: String, f: (Cat) -> Cat) = copy(cats = cats.map { if (it.id == id) f(it) else it })

    /** Katze samt ihrem Verlauf entfernen. */
    fun without(id: String) = copy(
        cats = cats.filter { it.id != id }, entries = entries.filter { it.cat != id },
        snoozed = snoozed.filterKeys { !it.endsWith(":$id") }, notified = notified.filterKeys { !it.endsWith(":$id") },
    )

    /** Futter, Klo und Medikamente nach 180 Tagen vergessen (den jeweils letzten nie), Gewicht und Tierarzt bleiben. */
    fun pruned(now: Long): CatsState {
        val keep = entries.groupBy { it.kind to it.cat }.values.mapNotNull { l -> l.maxByOrNull { it.at }?.id }.toSet()
        return copy(entries = entries.filter { it.kind == Care.WEIGHT || it.kind == Care.VET || it.id in keep || now - it.at < 180L * 24 * 3_600_000 })
    }

    fun json(): JSONObject = JSONObject().put("version", 1)
        .put("cats", JSONArray(cats.map { it.json() })).put("entries", JSONArray(entries.map { it.json() }))
        .put("litter", litter.json()).put("remind", remind).put("quietFrom", quietFrom).put("quietTo", quietTo)
        .put("snoozed", JSONObject(snoozed)).put("notified", JSONObject(notified)).put("stamps", JSONObject(stamps))

    companion object {
        fun from(j: JSONObject): CatsState {
            val base = CatsState()
            fun <T> list(k: String, f: (JSONObject) -> T?): List<T> =
                j.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { f(a.getJSONObject(it)) } }.orEmpty()
            fun longs(k: String): Map<String, Long> = j.optJSONObject(k)?.let { o -> o.keys().asSequence().associateWith { o.getLong(it) } }.orEmpty()
            return CatsState(
                list("cats", Cat::from), list("entries", Entry::from), Plan.from(j.optJSONObject("litter"), base.litter),
                j.optBoolean("remind"), j.optInt("quietFrom", base.quietFrom), j.optInt("quietTo", base.quietTo),
                longs("snoozed"), longs("notified"), longs("stamps"),
            )
        }

        /** Übernahme aus dem alten OWL-Widget: Katzenname → Sekunden seit 1970. */
        fun fromOldWidget(fed: Map<String, Double>): CatsState {
            val cats = listOf("Lillith", "Lucifer", "Mia").mapIndexed { i, n -> Cat(n.lowercase(), n, CatLook.PRESETS[i]) }
            return CatsState(cats, cats.mapNotNull { c -> fed[c.name]?.let { Entry.new(Care.FOOD, c.id, (it * 1000).toLong()) } })
        }
    }
}
