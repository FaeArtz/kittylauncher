package art.faeartz.kittylauncher.ui

import android.annotation.SuppressLint
import android.content.Context

/** Erkennt das Wischen nach unten auf der Startseite. Zählt nur, wenn die App-Liste schon zu war, als der Finger kam. */
class PullDown(private val far: Float) {
    private var active = false
    private var way = 0f

    fun start(closed: Boolean) { active = closed; way = 0f }

    /** Fingerbewegung, nach unten positiv. Hoch zählt zurück, ein Zittern macht so nichts aus. */
    fun move(dy: Float) { way += dy }

    /** Losgelassen: war es insgesamt weit genug? */
    fun end(): Boolean = (active && way >= far).also { active = false }
}

object Notifications {
    /** Android bietet dafür keine öffentliche Methode; fehlt sie auf einem Gerät, passiert nichts. */
    @SuppressLint("WrongConstant", "PrivateApi")
    fun open(context: Context) {
        runCatching { Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(context.getSystemService("statusbar")) }
            .onFailure { android.util.Log.w("kitty", "notifications panel: $it") }
    }
}
