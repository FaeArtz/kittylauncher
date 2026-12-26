package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.cats.Cats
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
    }
    private val _placements = MutableStateFlow(store.placements)
    val placements: StateFlow<List<Placement>> = _placements

    fun host(p: Placement): WidgetHost? {
        hosts[p.instance]?.let { return it }
        val src = catalog.source(p.widget) ?: return null
        return WidgetHost(app, app.proot, app.scope, p.instance, p.widget, src, store, permissions, actions).also { hosts[p.instance] = it }
    }

    /** Neue Quelle (Store-Update): laufende Kacheln dieses Widgets schließen, sie laden beim nächsten Zeigen neu. */
    fun reload(widget: String) {
        val stale = _placements.value.filter { it.widget == widget }.mapNotNull { hosts.remove(it.instance) }
        app.scope.launch { stale.forEach { it.close() } }
        _generation.value++
    }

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
    fun add(entry: CatalogEntry, w: Int, h: Int, fromPage: Int, cols: Int, rows: Int): Placement {
        val list = _placements.value
        val ww = w.coerceIn(1, cols)
        val hh = h.coerceIn(1, rows)
        var page = fromPage.coerceAtLeast(1)
        while (true) {
            for (r in 0..rows - hh) for (c in 0..cols - ww) {
                val p = Placement(UUID.randomUUID().toString(), entry.id, page, c, r, ww, hh)
                if (list.none { it.overlaps(p) }) {
                    update(list + p)
                    return p
                }
            }
            page++
        }
    }

    fun remove(p: Placement) {
        app.scope.launch { hosts.remove(p.instance)?.close() }
        store.forget(p.instance)
        update(_placements.value.filter { it.instance != p.instance })
    }

    /** Store-Widget ganz entfernen: alle Kacheln davon, die Datei und seine Rechte. */
    fun uninstallStore(id: String) {
        val widget = "store:$id"
        _placements.value.filter { it.widget == widget }.forEach(::remove)
        storeClient.uninstall(id)
        permissions.forget(widget)
    }

    /** Größe oder Stelle ändern, wenn Platz ist; sonst bleibt alles wie es war. */
    fun move(p: Placement, to: Placement, cols: Int, rows: Int): Boolean {
        val fits = to.col >= 0 && to.row >= 0 && to.w >= 1 && to.h >= 1 && to.col + to.w <= cols && to.row + to.h <= rows && to.page >= 1
        val others = _placements.value.filter { it.instance != p.instance }
        if (!fits || others.any { it.overlaps(to) }) return false
        update(others + to)
        return true
    }

    /** Seiten nach Seite 1 (Uhr): so viele, wie Widgets belegen. */
    val pageCount: Int get() = (_placements.value.maxOfOrNull { it.page } ?: 0)

    private fun update(v: List<Placement>) {
        _placements.value = v
        store.placements = v
    }
}
