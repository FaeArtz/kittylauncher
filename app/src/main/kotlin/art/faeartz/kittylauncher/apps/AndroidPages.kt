package art.faeartz.kittylauncher.apps

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import art.faeartz.kittylauncher.ui.tr

/**
 * Öffnet die erste Seite, die es auf diesem Handy gibt. Hersteller lassen einzelne Seiten von Android weg, ein nacktes
 * startActivity stürzt dort ab. Ein Test achtet darauf, dass Android-Seiten nur abgesichert geöffnet werden.
 */
internal fun Context.openAndroid(vararg pages: Intent): Boolean {
    for (i in pages) if (runCatching { startActivity(if (this is Activity) i else i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
    Toast.makeText(this, tr("your phone doesn't have this page"), Toast.LENGTH_LONG).show()
    return false
}

internal fun Context.appInfo() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))

internal fun Context.notificationPage() = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

/** Öffnet etwas in einer anderen App; gibt es keine passende, sagt es das, statt abzustürzen. */
internal fun Context.openElsewhere(i: Intent): Boolean =
    runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
        Toast.makeText(this, tr("no app on your phone can open this"), Toast.LENGTH_LONG).show()
    }.isSuccess

/**
 * Nach zweimal Ablehnen zeigt Android keinen Dialog mehr und sagt sofort nein, ein Knopf täte dann sichtbar nichts.
 * So schnell antwortet kein Mensch: dann geht stattdessen die Seite in den Einstellungen auf.
 */
internal object PermissionAsk {
    private const val HUMAN_MS = 700L
    private var asked = 0L
    fun silent(took: Long, rationale: Boolean) = took < HUMAN_MS && !rationale

    /** Statt launch(): merkt sich, wann gefragt wurde. */
    fun launch(with: ActivityResultLauncher<String>, name: String) { asked = SystemClock.elapsedRealtime(); with.launch(name) }

    /** Für ein Nein; true, wenn dafür die Seite von Android aufging. */
    fun refused(from: Activity, name: String): Boolean {
        if (!silent(SystemClock.elapsedRealtime() - asked, from.shouldShowRequestPermissionRationale(name))) return false
        Toast.makeText(from, tr("android doesn't ask again, you can allow it here"), Toast.LENGTH_LONG).show()
        return if (name == Manifest.permission.POST_NOTIFICATIONS) from.openAndroid(from.notificationPage(), from.appInfo()) else from.openAndroid(from.appInfo())
    }
}
