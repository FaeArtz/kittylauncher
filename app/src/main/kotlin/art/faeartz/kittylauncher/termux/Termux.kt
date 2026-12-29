package art.faeartz.kittylauncher.termux

import art.faeartz.kittylauncher.ui.tr
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import art.faeartz.kittylauncher.agent.Shell
import art.faeartz.kittylauncher.owl.SourceOutput
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Termux als zweites Linux neben dem Arch, über Termux' offizielle RUN_COMMAND-Schnittstelle
 * (github.com/termux/termux-app/wiki/RUN_COMMAND-Intent). In Termux muss `allow-external-apps = true`
 * stehen, und kittylauncher braucht die Berechtigung "Befehle in Termux ausführen".
 * Android trennt die Apps: auf Termux' Dateien greifen wir nie direkt zu.
 */
class Termux(private val context: Context) {
    val installed: Boolean
        get() = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    val permitted: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Kurz, für Fehlermeldungen; null = bereit (ob allow-external-apps stimmt, zeigt erst ein Lauf). */
    fun problem(): String? = when {
        !installed -> tr("termux is not installed")
        !permitted -> tr("kittylauncher may not run commands in termux yet")
        else -> null
    }

    /**
     * [script] mit bash im Hintergrund, stdout und stderr getrennt zurück. Blockiert, also nicht im
     * Main-Thread aufrufen. 124 = Zeit abgelaufen, 127 = Termux nicht erreichbar.
     */
    fun run(script: String, timeoutSec: Double): SourceOutput {
        problem()?.let { return SourceOutput("", it, 127) }
        val id = nextId.incrementAndGet()
        val result = CompletableFuture<Bundle>()
        pending[id] = result
        val reply = PendingIntent.getBroadcast(
            context, id,
            Intent(context, TermuxResultReceiver::class.java).putExtra(EXTRA_ID, id),
            // MUTABLE: Termux trägt das Ergebnis in genau diesen Intent ein
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val intent = TermuxIntents.background(script).apply { putExtra(EXTRA_PENDING_INTENT, reply) }
        val sent = send(intent)
        if (sent != null) { pending.remove(id); return SourceOutput("", sent, 127) }
        val bundle = runCatching { result.get((timeoutSec * 1000).toLong(), TimeUnit.MILLISECONDS) }.getOrNull()
        pending.remove(id)
        bundle ?: return SourceOutput("", tr("termux did not answer within {} s (is allow-external-apps on?)", timeoutSec.toInt()), 124)
        return TermuxIntents.result(
            bundle.getString(RESULT_STDOUT), bundle.getString(RESULT_STDERR),
            if (bundle.containsKey(RESULT_EXIT_CODE)) bundle.getInt(RESULT_EXIT_CODE) else null,
            bundle.getInt(RESULT_ERR, -1), bundle.getString(RESULT_ERRMSG),
        )
    }

    /**
     * Eine Termux-Sitzung, sichtbar in der Termux-App; mit [command] läuft der zuerst, danach bleibt die
     * Shell offen. Ohne Befehl einfach Termux öffnen. Gibt eine Fehlermeldung zurück oder null.
     */
    fun openSession(from: Context, command: String?, label: String): String? {
        if (!installed) return problem()
        if (command != null) {
            problem()?.let { return it }
            send(TermuxIntents.session(command, label))?.let { return it }
        }
        // Termux selbst nach vorne holen: aus dem Hintergrund darf Termux keine Activity starten
        val launch = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return tr("can't open termux")
        from.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }

    /** Skripte in ~/.shortcuts (wie Termux:Widget); tasks/ laufen im Hintergrund. */
    fun shortcuts(): Result<List<TermuxShortcut>> {
        val r = run(TermuxIntents.LIST_SHORTCUTS, 10.0)
        if (r.code != 0) return Result.failure(IllegalStateException(r.err.ifBlank { "error ${r.code}" }.lines().first()))
        return Result.success(TermuxIntents.parseShortcuts(r.out))
    }

    fun runShortcut(from: Context, s: TermuxShortcut): String? =
        if (s.background) { Thread { run("exec ${Shell.quote(s.path)}", 600.0) }.start(); null }
        else openSession(from, "${Shell.quote(s.path)}", s.name)

    private fun send(intent: Intent): String? = runCatching {
        try { context.startService(intent) } catch (_: IllegalStateException) {
            // App im Hintergrund (Widget-Tick nach dem Verlassen): dann als Vordergrunddienst
            context.startForegroundService(intent)
        }
        null
    }.getOrElse { e ->
        when (e) {
            is SecurityException -> tr("termux refused: permission missing")
            else -> e.message ?: tr("can't reach termux")
        }
    }

    companion object {
        const val PACKAGE = "com.termux"
        const val PERMISSION = "com.termux.permission.RUN_COMMAND"
        const val SERVICE = "com.termux.app.RunCommandService"
        const val ACTION = "com.termux.RUN_COMMAND"
        const val PREFIX = "/data/data/com.termux/files/usr"
        const val HOME = "/data/data/com.termux/files/home"
        const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
        const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
        const val EXTRA_LABEL = "com.termux.RUN_COMMAND_LABEL"
        const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
        const val RESULT_BUNDLE = "result"
        const val RESULT_STDOUT = "stdout"
        const val RESULT_STDERR = "stderr"
        const val RESULT_EXIT_CODE = "exitCode"
        const val RESULT_ERR = "err"
        const val RESULT_ERRMSG = "errmsg"
        /** Eine Zeile für termux.properties; im Termux-Terminal einmal ausführen. */
        const val SETUP_COMMAND = "mkdir -p ~/.termux && echo 'allow-external-apps = true' >> ~/.termux/termux.properties && termux-reload-settings"

        internal const val EXTRA_ID = "art.faeartz.kittylauncher.termux.id"
        private val nextId = AtomicInteger(0)
        internal val pending = ConcurrentHashMap<Int, CompletableFuture<Bundle>>()
    }
}

/** Ein Skript aus ~/.shortcuts. */
data class TermuxShortcut(val name: String, val path: String, val background: Boolean)

/** Bekommt das Ergebnis eines Hintergrund-Befehls von Termux zurück. */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(Termux.EXTRA_ID, -1)
        val bundle = intent.getBundleExtra(Termux.RESULT_BUNDLE) ?: Bundle()
        Termux.pending[id]?.complete(bundle)
    }
}
