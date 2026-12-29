package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import art.faeartz.kittylauncher.cats.Cats
import art.faeartz.kittylauncher.pet.Pets
import art.faeartz.kittylauncher.terminal.TileTerminals

/** In Kotlin gebaute Widgets: haben keinen Quelltext, aus dem sich das lesen ließe. */
data class NativeWidget(val id: String, val title: String, val category: String, val w: Int, val h: Int, val about: String,
    val commands: List<String> = emptyList(), val actions: List<String> = emptyList()) {
    companion object {
        val ALL get() = listOf(
            NativeWidget(Cats.WIDGET, "cats", "daily", 4, 2, tr("Pixel cats that show who is hungry: food, litter, medication, weight, vet, with history and reminders"),
                actions = listOf(tr("reminders (off until you switch them on)"))),
            NativeWidget(TileTerminals.WIDGET, "terminal", "linux", 4, 3, tr("A real terminal on your home screen, a shell or a program like btop. Tap to start it and to type, hold to pick the command"),
                commands = listOf(tr("the shell or command you choose, once you tap the tile"))),
            NativeWidget(Pets.WIDGET, "pet", "games", 4, 2, tr("A pixel pet that lives on your home screen. Stroke it, feed it, throw a ball. It dances to your music, sleeps at night and never gets sick. Twelve animals, hold the tile to choose")),
        )
        fun of(id: String): NativeWidget? = ALL.firstOrNull { it.id == id }
    }
}

/** Ein Widget im Regal, egal woher; genau eins von [local] und [store] ist gesetzt. */
data class ShelfItem(
    val key: String, val name: String, val about: String, val w: Int, val h: Int, val category: String, val state: State,
    val local: CatalogEntry? = null, val store: StoreEntry? = null,
    /** Tut ohne eingerichtetes Linux nichts Sinnvolles. */
    val needsLinux: Boolean = false,
    /** Seit dem letzten Besuch im Store dazugekommen. */
    val fresh: Boolean = false,
) {
    enum class State { BUILT_IN, IMPORTED, NEW, INSTALLED, UPDATE }
}

/** Stellt eingebaute, importierte und Store-Widgets zusammen und filtert sie. */
object Shelf {
    const val ALL = "all"
    const val UPDATES = "updates"
    const val MINE = "mine"
    const val FRESH = "new"
    /** Reihenfolge der bekannten Kategorien; andere aus dem Store kommen dahinter. */
    private val ORDER = listOf("daily", "time", "music & art", "linux", "games", "pen & paper")
    private val BUILT_IN = mapOf(
        "asset:notes.owl" to "daily", "asset:wetter.owl" to "daily", "asset:akku.owl" to "daily",
        "asset:calendar.owl" to "time", "asset:uhr.owl" to "time", "asset:song.owl" to "music & art",
        "asset:system.owl" to "linux", "asset:updates.owl" to "linux",
        "asset:claude-potion.owl" to "linux", "asset:claude-rings.owl" to "linux", "asset:agent-room.owl" to "linux", "asset:2048.owl" to "games",
    )

    private val LINUX_RIGHTS = setOf(RightKinds.SHELL, RightKinds.FILES)
    fun needsLinux(rights: org.json.JSONObject) = RightKinds.used(rights).any { it in LINUX_RIGHTS }

    /** [linux]: IDs der eigenen Widgets, die Linux brauchen. [seen]: Store-IDs vom letzten Besuch, null = erster Besuch, dann ist nichts neu. */
    fun of(local: List<CatalogEntry>, store: List<StoreEntry>, linux: Set<String> = emptySet(), seen: Set<String>? = null, installedSha: (String) -> String?): List<ShelfItem> {
        val inStore = store.map { "store:${it.id}" }.toSet()
        // Installierte stehen als Store-Eintrag da; nur ohne Store (offline, dort entfernt) aus dem eigenen Bestand
        val own = local.filter { it.id !in inStore }.map { e ->
            val n = NativeWidget.of(e.id)
            val (w, h) = if (n != null) n.w to n.h else size(e.source)
            ShelfItem(e.id, e.title, n?.about ?: tr(about(e.source)), w, h, n?.category ?: BUILT_IN[e.id].orEmpty(),
                if (e.bundled) ShelfItem.State.BUILT_IN else if (e.fromStore) ShelfItem.State.INSTALLED else ShelfItem.State.IMPORTED, local = e,
                needsLinux = e.id in linux || n?.commands?.isNotEmpty() == true)
        }
        return own + store.map { e ->
            val sha = installedSha(e.id)
            ShelfItem("store:${e.id}", e.name, e.description, e.w, e.h, e.category,
                if (sha == null) ShelfItem.State.NEW else if (sha != e.sha256) ShelfItem.State.UPDATE else ShelfItem.State.INSTALLED, store = e,
                needsLinux = needsLinux(e.rights), fresh = sha == null && seen != null && e.id !in seen)
        }
    }

    private fun mine(i: ShelfItem) = i.state != ShelfItem.State.BUILT_IN && i.state != ShelfItem.State.NEW

    /** Nur, was es gerade gibt: ohne Updates kein "updates". */
    fun filters(items: List<ShelfItem>): List<String> = buildList {
        add(ALL)
        if (items.any { it.state == ShelfItem.State.UPDATE }) add(UPDATES)
        if (items.any { it.fresh }) add(FRESH)
        if (items.any(::mine)) add(MINE)
        val used = items.map { it.category }.filter { it.isNotEmpty() }.toSet()
        addAll(ORDER.filter { it in used }); addAll((used - ORDER.toSet()).sorted())
    }

    /** Alle Wörter müssen vorkommen; Treffer im Namen stehen vorn. */
    fun find(items: List<ShelfItem>, query: String, filter: String, noLinux: Boolean = false): List<ShelfItem> {
        val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
        return items.filter { i ->
            !(noLinux && i.needsLinux) && when (filter) { ALL -> true; FRESH -> i.fresh; UPDATES -> i.state == ShelfItem.State.UPDATE; MINE -> mine(i); else -> i.category == filter } &&
                words.all { it in "${i.name} ${i.about} ${i.category}".lowercase() }
        }.sortedBy { i -> if (words.isNotEmpty() && words.all { it in i.name.lowercase() }) 0 else 1 }
    }

    /** `size: 4x2` aus dem Quelltext, sonst 2×2. */
    fun size(src: String): Pair<Int, Int> = Regex("""^\s*size:\s*(\d+)(?:\.\d+)?\s*x\s*(\d+)""", RegexOption.MULTILINE).find(src)?.destructured
        ?.let { (w, h) -> w.toInt().coerceIn(1, GRID_COLS) to h.toInt().coerceIn(1, 8) } ?: (2 to 2)

    fun about(src: String): String = Regex("""\bdescription:\s*"([^"]*)"""").find(src)?.groupValues?.get(1).orEmpty()

    /** Mitgeliefertes Bild eines eingebauten Widgets. */
    fun picture(context: Context, id: String): ImageBitmap? = runCatching {
        val name = NativeWidget.of(id)?.title ?: id.removePrefix("asset:").removeSuffix(".owl").also { require(id.startsWith("asset:")) }
        context.assets.open("previews/$name.png").use { BitmapFactory.decodeStream(it) }.asImageBitmap()
    }.getOrNull()
}
