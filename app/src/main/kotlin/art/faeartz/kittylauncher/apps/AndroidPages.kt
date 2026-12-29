package art.faeartz.kittylauncher.apps

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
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
