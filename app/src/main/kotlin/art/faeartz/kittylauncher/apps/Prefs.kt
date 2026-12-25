package art.faeartz.kittylauncher.apps

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import art.faeartz.kittylauncher.agent.Agent

/** Einstellungen als Compose-State, gespeichert in SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("kitty", Context.MODE_PRIVATE)

    var showIcons by mutableStateOf(sp.getBoolean("icons", true)); private set
    var agent by mutableStateOf(Agent.byId(sp.getString("agent", null))); private set
    var favorites by mutableStateOf(sp.getString("favorites", "")!!.split('\n').filter { it.isNotEmpty() }); private set
    var layout by mutableStateOf(sp.getString("layout", "de")!!); private set
    /** Zugeklappte Gruppen im Drawer, als "tab:Gruppe". */
    var collapsed by mutableStateOf(sp.getStringSet("collapsed", emptySet())!!.toSet()); private set

    fun chooseIcons(on: Boolean) { showIcons = on; sp.edit().putBoolean("icons", on).apply() }
    fun chooseAgent(a: Agent?) { agent = a; sp.edit().putString("agent", a?.id).apply() }
    fun toggleFavorite(key: String) { favorites = Favorites.toggle(favorites, key); sp.edit().putString("favorites", favorites.joinToString("\n")).apply() }
    fun chooseLayout(l: String) { layout = l; sp.edit().putString("layout", l).apply() }
    fun toggleCollapsed(key: String) {
        collapsed = if (key in collapsed) collapsed - key else collapsed + key
        sp.edit().putStringSet("collapsed", collapsed).apply()
    }
}
