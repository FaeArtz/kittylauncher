package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import org.json.JSONArray
import org.json.JSONObject

/**
 * Was zwei Handys teilen, als flache Liste einzelner Angaben ("cat/<id>/name", "entry/<id>" …), jede mit der Zeit
 * ihrer letzten Änderung. Beim Zusammenführen gewinnt je Angabe die neuere. Gelöschtes bleibt als leere Angabe stehen,
 * sonst brächte das andere Handy es zurück. Erinnerungen, Ruhezeit und "später" bleiben auf dem Gerät.
 */
data class Item(val at: Long, val value: String?)

object Shared {
    const val VERSION = 1
    /** Gelöschtes so lange merken; länger ohne Abgleich, und es kann wieder auftauchen. */
    private const val KEEP_GONE = 400L * 24 * 3_600_000

    /** Der geteilte Teil eines Standes: Angabe → Wert. */
    fun flatten(s: CatsState): Map<String, String> = buildMap {
        put("litter", plan(s.litter))
        for (c in s.cats) {
            val k = "cat/${c.id}"
            put(k, "1")
            put("$k/name", c.name)
            put("$k/look", canonical(c.look.json()))
            put("$k/food", plan(c.food))
            put("$k/meds", plan(c.meds))
            put("$k/vet", c.vetAt?.toString().orEmpty())
        }
        for (e in s.entries) put("entry/${e.id}", canonical(e.json()))
    }

    /** Nach einer Änderung: neue Zeit für alles, was sich zwischen [old] und [new] geändert hat oder verschwunden ist. */
    fun stamp(old: CatsState, new: CatsState, now: Long): CatsState {
        val a = flatten(old)
        val b = flatten(new)
        val stamps = HashMap(old.stamps)
        for (k in a.keys + b.keys) if (a[k] != b[k]) stamps[k] = maxOf(now, (old.stamps[k] ?: 0) + 1)
        return new.copy(stamps = stamps)
    }

    fun items(s: CatsState): Map<String, Item> {
        val f = flatten(s)
        return (f.keys + s.stamps.keys).associateWith { Item(s.stamps[it] ?: 0, f[it]) }
    }

    fun merge(a: Map<String, Item>, b: Map<String, Item>, now: Long): Map<String, Item> =
        (a.keys + b.keys).associateWith { k -> newer(a[k], b[k])!! }.filterValues { it.value != null || now - it.at < KEEP_GONE }

    private fun newer(a: Item?, b: Item?): Item? = when {
        a == null -> b
        b == null -> a
        a.at != b.at -> if (a.at > b.at) a else b
        // Gleich alt und verschieden: beide Handys müssen dasselbe wählen
        else -> if (a.value.orEmpty() >= b.value.orEmpty()) a else b
    }

    /** Zurück in einen Stand. Reihenfolge wie bisher auf diesem Gerät, Neues hinten. Kaputte Angaben fallen weg. */
    fun apply(local: CatsState, items: Map<String, Item>): CatsState {
        fun v(k: String) = items[k]?.value
        val ids = items.filter { (k, i) -> k.startsWith("cat/") && k.count { it == '/' } == 1 && i.value != null }.keys.map { it.removePrefix("cat/") }
        val order = local.cats.withIndex().associate { it.value.id to it.index }
        val cats = ids.sortedWith(compareBy({ order[it] ?: Int.MAX_VALUE }, { it })).mapNotNull { id ->
            val base = local.cats.firstOrNull { it.id == id }
            val look = v("cat/$id/look")?.let { runCatching { CatLook.from(JSONObject(it)) }.getOrNull() } ?: base?.look ?: return@mapNotNull null
            val empty = Cat(id, "cat", look)
            Cat(
                id, v("cat/$id/name")?.take(60)?.ifBlank { null } ?: empty.name, look,
                plan(v("cat/$id/food"), empty.food), plan(v("cat/$id/meds"), empty.meds), v("cat/$id/vet")?.toLongOrNull(),
            )
        }
        val known = cats.map { it.id }.toSet()
        val entries = items.filter { (k, i) -> k.startsWith("entry/") && i.value != null }.values
            .mapNotNull { runCatching { Entry.from(JSONObject(it.value!!)) }.getOrNull() }
            .filter { it.cat == null || it.cat in known }.sortedWith(compareBy({ it.at }, { it.id }))
        return local.copy(cats = cats, entries = entries, litter = plan(v("litter"), local.litter), stamps = items.mapValues { it.value.at })
    }

    /**
     * Beim ersten Verbinden: dieselbe Katze heißt auf beiden Handys gleich, hat aber verschiedene IDs. Dann die ID der
     * anderen Seite übernehmen, samt Verlauf; deren Einstellungen gewinnen.
     */
    fun adopt(local: CatsState, remote: Map<String, Item>): CatsState {
        val there = remote.keys.filter { it.endsWith("/name") && remote["cat/" + it.removePrefix("cat/").removeSuffix("/name")]?.value != null }
            .associate { remote[it]?.value.orEmpty().trim().lowercase() to it.removePrefix("cat/").removeSuffix("/name") }
        val here = local.cats.map { it.id }.toSet()
        val map = local.cats.mapNotNull { c -> there[c.name.trim().lowercase()]?.takeIf { it != c.id && it !in here }?.let { c.id to it } }.toMap()
        // Auch gleiche IDs: beim Beitreten gilt, was schon geteilt ist
        val taken = there.values.toSet()
        val stamps = local.stamps.filterKeys { k -> map.keys.none { k == "cat/$it" || k.startsWith("cat/$it/") } && taken.none { k == "cat/$it" || k.startsWith("cat/$it/") } && k != "litter" }
        return local.copy(
            cats = local.cats.map { c -> map[c.id]?.let { c.copy(id = it) } ?: c },
            entries = local.entries.map { e -> map[e.cat]?.let { e.copy(cat = it) } ?: e },
            snoozed = emptyMap(), notified = emptyMap(), stamps = stamps,
        )
    }

    fun encode(items: Map<String, Item>): String = JSONObject().put("kittylauncher", "cats").put("version", VERSION)
        .put("items", JSONObject().apply {
            items.toSortedMap().forEach { (k, i) -> put(k, JSONObject().put("t", i.at).apply { i.value?.let { put("v", it) } }) }
        }).toString()

    /** Wirft, wenn es keine Katzendatei ist: dann darf sie nicht überschrieben werden. */
    fun decode(text: String): Map<String, Item> {
        val j = JSONObject(text)
        check(j.optString("kittylauncher") == "cats") { tr("this file does not belong to the cats") }
        check(j.getInt("version") <= VERSION) { tr("this file is from a newer version, please update kittylauncher") }
        val o = j.getJSONObject("items")
        return o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { Item(it.getLong("t"), if (it.has("v")) it.getString("v") else null) } }
    }

    private fun plan(p: Plan) = canonical(p.json())
    private fun plan(s: String?, fallback: Plan) = runCatching { Plan.from(JSONObject(s!!), fallback) }.getOrDefault(fallback)

    /** JSON mit sortierten Schlüsseln: gleicher Inhalt gibt immer denselben Text. */
    private fun canonical(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(v.get(it)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.get(it)) }
        is String -> JSONObject.quote(v)
        is Double -> if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        else -> v.toString()
    }
}
