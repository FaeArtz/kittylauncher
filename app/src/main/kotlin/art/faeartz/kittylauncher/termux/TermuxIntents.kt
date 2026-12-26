package art.faeartz.kittylauncher.termux

import android.content.Intent
import art.faeartz.kittylauncher.owl.SourceOutput

/** Die Intents an Termux und das Auswerten der Antwort; getrennt, damit es ohne Gerät testbar ist. */
object TermuxIntents {
    const val BASH = "${Termux.PREFIX}/bin/bash"

    /** Argumente für einen Hintergrund-Befehl. */
    fun backgroundArgs(script: String): Array<String> = arrayOf("-c", script)

    /** Argumente für eine Sitzung: erst der Befehl, dann bleibt eine Login-Shell offen. */
    fun sessionArgs(command: String): Array<String> = arrayOf("-lc", "$command; exec bash -l")

    fun background(script: String): Intent = base().apply {
        putExtra(Termux.EXTRA_ARGUMENTS, backgroundArgs(script))
        putExtra(Termux.EXTRA_BACKGROUND, true)
    }

    fun session(command: String, label: String): Intent = base().apply {
        putExtra(Termux.EXTRA_ARGUMENTS, sessionArgs(command))
        putExtra(Termux.EXTRA_BACKGROUND, false)
        // 0 = neue Sitzung, Termux öffnen
        putExtra(Termux.EXTRA_SESSION_ACTION, "0")
        putExtra(Termux.EXTRA_LABEL, label)
    }

    private fun base() = Intent(Termux.ACTION).setClassName(Termux.PACKAGE, Termux.SERVICE).apply {
        putExtra(Termux.EXTRA_PATH, BASH)
        putExtra(Termux.EXTRA_WORKDIR, Termux.HOME)
    }

    /**
     * Antwort → Quellen-Ergebnis. [err] ist -1 (RESULT_OK), wenn Termux selbst kein Problem hatte;
     * sonst steht in [errmsg] warum, z. B. allow-external-apps fehlt.
     */
    fun result(stdout: String?, stderr: String?, exitCode: Int?, err: Int, errmsg: String?): SourceOutput {
        if (err != -1) {
            val why = errmsg.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "error $err"
            val hint = if (why.contains("allow-external-apps", ignoreCase = true)) " (in termux: allow-external-apps = true)" else ""
            return SourceOutput(stdout.orEmpty(), "termux: $why$hint", exitCode ?: 127)
        }
        return SourceOutput(stdout.orEmpty(), stderr.orEmpty(), exitCode ?: 0)
    }

    /** Listet Dateien in ~/.shortcuts und ~/.shortcuts/tasks, eine pro Zeile, relativ. */
    const val LIST_SHORTCUTS = "cd ~/.shortcuts 2>/dev/null || exit 0; for f in * tasks/*; do [ -f \"\$f\" ] && printf '%s\\n' \"\$f\"; done; exit 0"

    fun parseShortcuts(out: String): List<TermuxShortcut> = out.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith(".") && "/." !in it && !it.contains("..") }
        .map { rel ->
            val background = rel.startsWith("tasks/")
            val name = rel.substringAfterLast('/').substringBeforeLast('.').ifEmpty { rel }
            TermuxShortcut(name, "${Termux.HOME}/.shortcuts/$rel", background)
        }
        .sortedBy { it.name.lowercase() }
        .toList()

    /**
     * Agent in Termux: fehlt er, fragt die Shell selbst nach (nichts ungefragt), installiert dann
     * nodejs mit pkg und den Agent mit npm. Danach bleibt die Shell offen.
     */
    fun agentCommand(binary: String, npmPackage: String, label: String, run: String): String {
        val q = art.faeartz.kittylauncher.agent.Shell.quote(npmPackage)
        // Kein exit: danach soll die Shell offen bleiben (sessionArgs hängt exec bash an)
        return "if command -v $binary >/dev/null || { " +
            "read -r -p '→ $label is missing in termux. install it now (nodejs + npm package)? [y/N] ' a; " +
            "case \"\$a\" in j|J|y|Y) pkg install -y nodejs && npm install -g $q;; *) false;; esac; }; then $run; fi"
    }
}
