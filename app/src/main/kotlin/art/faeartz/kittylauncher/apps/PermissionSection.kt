package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.BuildConfig
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.gesture.LockService
import art.faeartz.kittylauncher.owl.Media
import art.faeartz.kittylauncher.purr.Area
import art.faeartz.kittylauncher.screen.ScreenService
import art.faeartz.kittylauncher.termux.Termux
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette

/** null = gibt es auf diesem Handy nicht. */
internal fun Permission.granted(app: KittyApp): Boolean? {
    fun has(name: String) = app.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    return when (this) {
        Permission.NOTIFICATIONS -> app.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        Permission.BATTERY -> app.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(app.packageName) == true
        Permission.MICROPHONE -> has(Manifest.permission.RECORD_AUDIO)
        Permission.CALENDAR -> has(Manifest.permission.READ_CALENDAR)
        Permission.CONTACTS -> has(Manifest.permission.READ_CONTACTS)
        Permission.LOCATION -> has(Manifest.permission.ACCESS_COARSE_LOCATION)
        Permission.ACTIVITY -> has(Manifest.permission.ACTIVITY_RECOGNITION)
        Permission.STORAGE -> app.handy.allFilesGranted()
        Permission.INSTALL -> if (BuildConfig.SELF_UPDATE) app.packageManager.canRequestPackageInstalls() else null
        Permission.TERMUX -> if (app.termux.installed) app.termux.permitted else null
        Permission.READ_NOTIFICATIONS -> Media.allowed(app)
        Permission.LOCK -> LockService.ready
        Permission.SCREEN -> ScreenService.instance != null
    }
}

/** Dahin, wo man es bei Android ändert. Gefragt wird weiter erst dort, wo man es braucht. */
private fun Permission.open(from: Activity) {
    val pkg = Uri.parse("package:${from.packageName}")
    val page = when (this) {
        Permission.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, from.packageName)
        Permission.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        Permission.STORAGE -> if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg) else null
        Permission.INSTALL -> Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg)
        Permission.READ_NOTIFICATIONS -> return Media.askAccess(from)
        Permission.LOCK -> { LockService.setAvailable(from, true); Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        Permission.SCREEN -> { ScreenService.setAvailable(from, true); Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        else -> null
    }
    from.openAndroid(*listOfNotNull(page, from.appInfo()).toTypedArray())
}

@Composable
internal fun PermissionSection(app: KittyApp, from: Activity, go: (SettingsPage) -> Unit) {
    Text(tr("what kittylauncher may do on your phone. it asks when you use something that needs it, never before. tap one to change it in android."),
        color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
    val all = Permission.entries.map { it to it.granted(app) }.filter { it.second != null }
    for ((p, on) in all) {
        val first = if (on == true) null else p.firstStep(app.purrPrefs.allowed(Area.SCREEN))
        Row(Modifier.fillMaxWidth().clickable { if (first != null) go(first) else p.open(from) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(p.label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                Text(p.why, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                val hint = when {
                    first != null -> tr("first switch on \"screen\" under purr, tap to go there")
                    p != Permission.LOCK -> null
                    on != true -> tr("tap, then switch on \"kittylauncher lock gesture\"")
                    !app.prefs.locks -> tr("now pick \"lock the screen\" for a gesture in settings → {}", SettingsPage.HOME.label)
                    else -> null
                }
                if (hint != null) Text(hint, color = Palette.lilac, fontFamily = Mono, fontSize = 11.sp)
            }
            Text(if (on == true) tr("allowed") else tr("no"), color = if (on == true) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 13.sp)
        }
    }
    Text(tr("android gives these without asking"), color = Palette.pink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
    for (why in Permission.QUIET.values.distinct()) Text("· $why", color = Palette.dim, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
    Text(tr("what single widgets may do: long press the tile → more → permissions"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 16.dp))
}
