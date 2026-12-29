package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.apps.openElsewhere
import art.faeartz.kittylauncher.ui.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import art.faeartz.kittylauncher.terminal.TerminalActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Führt Widget-Aktionen aus. Rückgabe = Wert für `x = aktion(…)`, sonst null. Was es noch nicht gibt,
 * meldet sich einmal als kurzer Hinweis statt still nichts zu tun.
 */
class ActionRunner(private val context: Context) {
    private val warned = HashSet<String>()

    suspend fun run(host: WidgetHost, name: String, args: JSONArray): Any? {
        fun s(i: Int) = if (args.isNull(i)) "" else args.opt(i)?.toString() ?: ""
        RightKinds.ofAction(name)?.let { cat ->
            if (!host.allowed(cat)) {
                return main { Toast.makeText(context, tr("{}(): permission revoked ({})", name, RightKinds.label(cat)), Toast.LENGTH_SHORT).show() }
            }
        }
        return when (name) {
            "run" -> withContext(Dispatchers.IO) { host.runForValue(s(0)) }
            "terminal" -> main { host.openTerminal(context, s(0), s(1).ifEmpty { null }) }
            "url", "open" -> main {
                val uri = Uri.parse(s(0))
                if (uri.scheme in setOf("https", "http", "mailto", "tel", "sms", "geo")) {
                    context.openElsewhere(Intent(Intent.ACTION_VIEW, uri))
                }
            }
            "androidApp" -> main {
                val pkg = s(0).substringBefore('@')
                context.packageManager.getLaunchIntentForPackage(pkg)?.let { context.openElsewhere(it) } ?: Toast.makeText(context, tr("this app is not installed"), Toast.LENGTH_SHORT).show()
            }
            "copy" -> main {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText(tr("widget"), s(0)))
            }
            "notify" -> main { Toast.makeText(context, listOf(s(0), s(1)).filter { it.isNotEmpty() }.joinToString(": "), Toast.LENGTH_SHORT).show() }
            "haptic" -> main {
                context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
            }
            "refresh" -> null
            "media" -> main { Media.control(context, s(0), args.optDouble(1).takeIf { !it.isNaN() }) }
            "calendar" -> main {
                if (s(0) == "request") PhoneCalendar.ask(context) else PhoneCalendar.open(context, args.opt(1))
            }
            "web" -> main { host.steerWeb(s(0)) }
            else -> main {
                if (warned.add(name)) Toast.makeText(context, tr("kittylauncher can't do {}() yet", name), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private suspend fun main(block: () -> Unit): Any? {
        withContext(Dispatchers.Main) { runCatching(block) }
        return null
    }
}
