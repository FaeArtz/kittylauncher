package art.faeartz.kittylauncher.purr

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Welche purr-Bereiche an sind (alle aus, bis der Mensch sie anmacht) und welche Ordner Linux erreicht. */
class PurrPrefs(context: Context) {
    private val sp = context.getSharedPreferences("purr", Context.MODE_PRIVATE)

    var areas by mutableStateOf(sp.getStringSet("areas", emptySet())!!.mapNotNull(Area::byId).toSet()); private set
    /** Name → Tree-URI, in der Reihenfolge des Freigebens. */
    var folders by mutableStateOf(readFolders()); private set

    fun allowed(a: Area) = a in areas

    fun setArea(a: Area, on: Boolean) {
        areas = if (on) areas + a else areas - a
        sp.edit().putStringSet("areas", areas.map { it.id }.toSet()).apply()
    }

    fun addFolder(name: String, tree: Uri) {
        folders = folders + (name to tree)
        saveFolders()
    }

    fun removeFolder(name: String) {
        folders = folders - name
        saveFolders()
    }

    private fun readFolders(): Map<String, Uri> = sp.getString("folders", "")!!.lines().filter { '\t' in it }
        .associate { it.substringBefore('\t') to Uri.parse(it.substringAfter('\t')) }

    private fun saveFolders() {
        sp.edit().putString("folders", folders.entries.joinToString("\n") { "${it.key}\t${it.value}" }).apply()
    }

    /** Schritte: Zählerstand zu Tagesbeginn (bzw. beim ersten Abruf des Tages). */
    fun stepsBase(day: String, now: Float): Pair<Float, Long> {
        val sameDay = sp.getString("stepsDay", null) == day
        val base = sp.getFloat("stepsBase", -1f)
        if (sameDay && base in 0f..now) return base to sp.getLong("stepsSince", 0)
        val since = System.currentTimeMillis() / 1000
        sp.edit().putString("stepsDay", day).putFloat("stepsBase", now).putLong("stepsSince", since).apply()
        return now to since
    }
}
