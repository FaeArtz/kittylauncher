package art.faeartz.kittylauncher.agent

/** Coding-Agents, die die Leiste ansprechen kann. Laufen im Arch, im Terminal. */
enum class Agent(val id: String, val label: String, val binary: String, val npmPackage: String, val about: String) {
    Claude("claude", "Claude Code", "claude", "@anthropic-ai/claude-code", "Anthropic, Login mit Claude-Konto oder API-Key"),
    OpenCode("opencode", "opencode", "opencode", "opencode-ai", "offen, viele Anbieter und lokale Modelle"),
    Codex("codex", "Codex", "codex", "@openai/codex", "OpenAI, Login mit ChatGPT-Konto oder API-Key");

    /** Startbefehl mit erstem Prompt; leerer Prompt = einfach starten. */
    fun command(prompt: String): String {
        val p = prompt.trim()
        if (p.isEmpty()) return binary
        return when (this) {
            OpenCode -> "$binary --prompt ${Shell.quote(p)}"
            else -> "$binary ${Shell.quote(p)}"
        }
    }

    /**
     * Installiert Node + Agent, falls nötig, und startet ihn. Danach bleibt eine Shell offen.
     * Eine kaputte Installation (z. B. von npm ohne --allow-scripts) fällt erst auf, wenn der Agent mit Fehler endet:
     * startet dann nicht einmal `--version`, wird er neu installiert. Im Normalfall kostet das nichts.
     */
    /** Node + Agent installieren; läuft als root (TerminalActivity rootCommand). */
    val install: String get() = "pacman -Syu --needed --noconfirm nodejs npm && npm install -g --allow-scripts=$npmPackage $npmPackage"

    /**
     * Startet den Agent als Benutzer. Ist die Installation kaputt (startet nicht einmal `--version`),
     * steht da, wie man sie repariert; reparieren braucht root, darum nicht von hier aus.
     */
    fun runOrHint(prompt: String): String {
        val run = command(prompt)
        return "$run || { $binary --version >/dev/null 2>&1 || echo '→ $label startet nicht. kittylauncher-einstellungen → agent: neu installieren'; }"
    }

    companion object {
        fun byId(id: String?): Agent? = entries.firstOrNull { it.id == id }
    }
}

object Shell {
    /** In einfache Anführungszeichen für sh; ' wird zu '\''. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
