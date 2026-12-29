package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.cats.Cats
import art.faeartz.kittylauncher.pet.Pets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Alle Widgets auf den Home-Seiten: wo sie liegen und ihre laufenden Hosts. */
class Widgets(private val app: KittyApp) {
    val storeClient = StoreClient(app)
    val catalog = Catalog(app, storeClient)
    val store = WidgetStore(app)
    val permissions = Permissions(app)
    private val actions = ActionRunner(app)
    private val hosts = HashMap<String, WidgetHost>()
    init {
        // Das Katzen-Widget war ein OWL-Widget; erst seine Werte übernehmen, dann die Kachel umhängen
        if (store.placements.any { it.widget == Cats.OLD_WIDGET }) {
            app.cats
            store.placements = store.placements.map { if (it.widget == Cats.OLD_WIDGET) it.copy(widget = Cats.WIDGET) else it }
        }
        // Das Pixeltier auch; aus der Fledermaus wird eine Fledermaus, die mehr kann
        if (store.placements.any { it.widget == Pets.OLD_WIDGET }) {
            store.placements = store.placements.map { if (it.widget == Pets.OLD_WIDGET) it.copy(widget = Pets.WIDGET) else it }
        }
        // Launcher beendet, während eine Kachel noch zurückzuholen war: ihre Werte liegen sonst für immer herum
        store.placements.map { it.instance }.toSet().let { store.forgetOthers(it); app.androidWidgets.tidy(it) }
    }
    private val _placements = MutableStateFlow(store.placements)
    private val _removed = MutableStateFlow<Placement?>(null)
    /** Zuletzt entfernte Kachel, solange man sie zurückholen kann; bis dahin bleiben ihre Werte gespeichert. */
    val removed: StateFlow<Placement?> = _removed
    val placements: StateFlow<List<Placement>> = _placements

    fun host(p: Placement): WidgetHost? {
        hosts[p.instance]?.let { return it }
        val src = catalog.source(p.widget) ?: return null
        return WidgetHost(app, app.proot, app.scope, p.instance, p.widget, src, store, permissions, actions).also { hosts[p.instance] = it }
    }

    val drafts by lazy { Drafts(app) }

    /** Läuft neben den Kacheln und hinterlässt nichts, siehe [endPreview]. */
    fun preview(d: Draft) = WidgetHost(app, app.proot, app.scope, "draft-" + UUID.randomUUID(), d.id, d.source, store, permissions, actions, quiet = true)

    fun endPreview(h: WidgetHost) { app.scope.launch { h.close(); store.forget(h.instance) } }

    /** Neue Quelle (Store-Update): laufende Kacheln dieses Widgets schließen, sie laden beim nächsten Zeigen neu. */
    fun reload(widget: String) {
        val stale = _placements.value.filter { it.widget == widget }.mapNotNull { hosts.remove(it.instance) }
        app.scope.launch { stale.forEach { it.close() } }
        _generation.value++
    }

    /** Andere Sprache: die eingebauten Widgets neu laden, ihre gespeicherten Werte bleiben. */
    fun relabel() = _placements.value.map { it.widget }.filter { it.startsWith("asset:") }.distinct().forEach(::reload)

    private val _generation = MutableStateFlow(0)
    /** Zählt Neuladungen; die Seiten holen ihre Hosts dann neu. */
    val generation: StateFlow<Int> = _generation

    /** Rechte geändert: laufende Kacheln merken es beim nächsten Abfragen von selbst, Fehlerleiste neu. */
    fun setAllowed(widget: String, cat: String, allowed: Boolean) {
        permissions.set(widget, cat, allowed)
        _placements.value.filter { it.widget == widget }.forEach { p -> hosts[p.instance]?.rightsChanged() }
    }

    /** Nach einem Wechsel Arch/Termux: Quellen neu abfragen. */
    fun rightsChanged(widget: String) {
        _placements.value.filter { it.widget == widget }.forEach { p -> hosts[p.instance]?.rightsChanged() }
    }

    /** Rechte und Größe, ohne das Widget zu starten. */
    suspend fun rights(src: String): JSONObject = Owl.call("rights", 0, JSONObject().put("src", src))

    /** Erste freie Stelle auf einer Seite ab [fromPage]; neue Seite, wenn alle voll sind. */
    fun add(entry: CatalogEntry, w: Int, h: Int, fromPage: Int, cols: Int, rows: Int): Placement = add(entry.id, w, h, fromPage, cols, rows)

    fun add(widget: String, w: Int, h: Int, fromPage: Int, cols: Int, rows: Int): Placement {
        val list = _placements.value
        val ww = w.coerceIn(1, cols)
        val hh = h.coerceIn(1, rows)
        var page = fromPage.coerceAtLeast(1)
        while (true) {
            for (r in 0..rows - hh) for (c in 0..cols - ww) {
                val p = Placement(UUID.randomUUID().toString(), widget, page, c, r, ww, hh)
                if (list.none { it.overlaps(p) }) {
                    update(list + p)
                    return p
                }
            }
            page++
        }
    }

    /** Nimmt die Kachel weg; [undoRemove] holt sie samt Werten zurück, bis [forgetRemoved] aufräumt. */
    fun remove(p: Placement) {
        _removed.value?.let(::forgetRemoved)
        take(p)
        _removed.value = p
    }

    fun undoRemove(rows: Int) {
        val p = _removed.value ?: return
        _removed.value = null
        update(_placements.value + Arrange.putBack(_placements.value, p, GRID_COLS, rows))
    }

    fun forgetRemoved(p: Placement) {
        if (_removed.value?.instance != p.instance) return
        _removed.value = null
        app.terminals.end(p.instance)
        app.pets.end(p.instance)
        if (AndroidWidgets.of(p.widget)) app.androidWidgets.forget(p.instance)
        store.forget(p.instance)
        if (lastWithClaude(p.widget, _placements.value.map { it.widget })) app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Mit dem letzten Claude-Widget geht auch, was es in ~/.claude/settings.json eingetragen hat
            val sources = Sources(app, app.proot)
            if (app.proot.installed && sources.file(CLAUDE_LINK).first.out.isNotBlank()) runCatching { sources.cmd("kitty-claude off", 30.0) }
        }
    }

    private fun take(p: Placement) {
        val host = hosts.remove(p.instance)
        app.scope.launch { host?.close() }
        update(_placements.value.filter { it.instance != p.instance })
    }

    /** Widget aus dem Store oder einer Datei ganz entfernen: alle Kacheln davon, die Datei und seine Rechte. */
    fun uninstall(widget: String) {
        _placements.value.filter { it.widget == widget }.forEach { take(it); store.forget(it.instance) }
        _removed.value?.takeIf { it.widget == widget }?.let(::forgetRemoved)
        if (widget.startsWith("store:")) storeClient.uninstall(widget.removePrefix("store:")) else catalog.forget(widget)
        permissions.forget(widget)
    }

    /** Größe ändern; was im Weg liegt, rutscht zur Seite. Ohne Platz bleibt alles wie es war. */
    fun resize(to: Placement, cols: Int, rows: Int): Boolean {
        update(Arrange.drop(_placements.value, to, cols, rows) ?: return false)
        return true
    }

    /** Ganze Seite an oder aus; gibt die Kachel zurück, wie sie jetzt liegt. */
    fun whole(p: Placement, on: Boolean): Placement {
        val to = if (on) Arrange.whole(_placements.value, p) else p.copy(full = false)
        update(_placements.value.map { if (it.instance == p.instance) to else it })
        return to
    }

    /** Neue Anordnung nach dem Ziehen. */
    fun arrange(v: List<Placement>) = update(v)

    /** Seiten nach Seite 1 (Uhr): so viele, wie Widgets belegen. */
    val pageCount: Int get() = (_placements.value.maxOfOrNull { it.page } ?: 0)

    private fun update(v: List<Placement>) {
        _placements.value = v
        store.placements = v
    }

    companion object {
        /** Widgets, die über assets/guest/kitty-claude erfahren, was Claude Code macht. */
        val CLAUDE = setOf("asset:claude-potion.owl", "asset:claude-rings.owl", "asset:agent-room.owl")
        private const val CLAUDE_LINK = "~/.local/state/kittylauncher/claude-link"

        fun lastWithClaude(gone: String, left: List<String>): Boolean = gone in CLAUDE && left.none { it in CLAUDE }
    }
}
