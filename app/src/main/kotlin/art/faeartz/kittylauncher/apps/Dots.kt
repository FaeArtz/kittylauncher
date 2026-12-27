package art.faeartz.kittylauncher.apps

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Punkt am Icon, wenn eine App eine Benachrichtigung hat. Nur auf Wunsch (Einstellungen, Standard aus). Gemerkt wird
 * allein, welche App es ist, nie was darin steht, und nichts davon landet auf der Platte.
 */
object Dots {
    /** "paket@nutzer" */
    var apps by mutableStateOf(emptySet<String>()); private set

    fun key(pkg: String, user: Long) = "$pkg@$user"
    fun on(item: LaunchItem) = item is LaunchItem.AndroidApp && key(item.packageName, item.user) in apps
    fun clear() { apps = emptySet() }

    /** Liest neu, was gerade in der Leiste steht (Main-Thread des Dienstes). */
    fun read(service: NotificationListenerService, user: (android.os.UserHandle) -> Long) {
        val all = runCatching { service.activeNotifications }.getOrNull() ?: return
        val ranks = service.currentRanking
        val rank = NotificationListenerService.Ranking()
        apps = all.filter { n -> counts(n) && (!ranks.getRanking(n.key, rank) || rank.canShowBadge()) }
            .mapTo(HashSet()) { key(it.packageName, user(it.user)) }
    }

    /** Laufende Musik, Downloads und Dienste sind keine Nachricht. */
    private fun counts(n: StatusBarNotification) = n.isClearable && n.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
}
