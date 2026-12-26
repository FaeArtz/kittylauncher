package art.faeartz.kittylauncher.screen

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Welche Apps Agents sehen und bedienen dürfen: einzeln ausgesucht (Standard) oder alle. */
class ScreenPrefs(context: Context) {
    private val sp = context.getSharedPreferences("screen", Context.MODE_PRIVATE)
    private val own = context.packageName
    var allApps by mutableStateOf(sp.getBoolean("all", false)); private set
    var picked by mutableStateOf(sp.getStringSet("apps", emptySet())!!.toSet()); private set
    private val pm = context.packageManager
    /** Nur INSTALL_PACKAGES (still); wer bloß fragen darf, landet im gesperrten Installationsdialog. */
    private fun installs(pkg: String) = pm.checkPermission("android.permission.INSTALL_PACKAGES", pkg) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val rules get() = ScreenRules(own, allApps, picked, ::installs)

    fun chooseAll(all: Boolean) { allApps = all; sp.edit().putBoolean("all", all).apply() }
    fun toggle(pkg: String) { picked = if (pkg in picked) picked - pkg else picked + pkg; sp.edit().putStringSet("apps", picked).apply() }
}
