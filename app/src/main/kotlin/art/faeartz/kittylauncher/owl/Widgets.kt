package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.KittyApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Alle Widgets auf den Home-Seiten: wo sie liegen und ihre laufenden Hosts. */
class Widgets(private val app: KittyApp) {
    val catalog = Catalog(app)
    val store = WidgetStore(app)
    private val actions = ActionRunner(app)
    private val hosts = HashMap<String, WidgetHost>()
    private val _placements = MutableStateFlow(store.placements)
    val placements: StateFlow<List<Placement>> = _placements

    fun host(p: Placement): WidgetHost? {
        hosts[p.instance]?.let { return it }
        val src = catalog.source(p.widget) ?: return null
        return WidgetHost(app, app.proot, app.scope, p.instance, src, store, actions).also { hosts[p.instance] = it }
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
