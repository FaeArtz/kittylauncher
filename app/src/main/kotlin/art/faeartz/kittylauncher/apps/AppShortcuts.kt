package art.faeartz.kittylauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** Schnellzugriffe, die Apps selbst anbieten ("new tab"). Android zeigt sie nur dem Standard-Launcher. */
object AppShortcuts {
    private const val MAX = 5

    class Entry(val info: ShortcutInfo, val label: String, val icon: ImageBitmap?)

    /** Leer, wenn die App keine hat oder kittylauncher nicht der Standard ist (IO). */
    fun of(context: Context, item: LaunchItem.AndroidApp): List<Entry> = runCatching {
        val apps = context.getSystemService(LauncherApps::class.java)
        if (!apps.hasShortcutHostPermission()) return emptyList()
        val query = LauncherApps.ShortcutQuery().setActivity(ComponentName(item.packageName, item.activity))
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        val density = context.resources.displayMetrics.densityDpi
        val user = if (item.user == 0L) Process.myUserHandle() else context.getSystemService(android.os.UserManager::class.java).getUserForSerialNumber(item.user) ?: return emptyList()
        val px = (24 * context.resources.displayMetrics.density).toInt()
        // Feste zuerst, dann die wechselnden, jeweils in der Reihenfolge der App
        apps.getShortcuts(query, user).orEmpty().filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(MAX).map { s ->
                Entry(s, (s.shortLabel ?: s.longLabel ?: s.id).toString(),
                    runCatching { apps.getShortcutIconDrawable(s, density)?.toBitmap(px, px)?.asImageBitmap() }.getOrNull())
            }
    }.getOrDefault(emptyList())

    fun start(context: Context, s: ShortcutInfo): Boolean =
        runCatching { context.getSystemService(LauncherApps::class.java).startShortcut(s, null, null) }.isSuccess
}
