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
    fun installAndRun(prompt: String, installed: Boolean, root: (String) -> String = { it }): String {
        val run = command(prompt)
        // Als eigener Benutzer brauchen pacman und npm -g sudo ([root])
        val install = "${root("pacman -Syu --needed --noconfirm nodejs npm")} && ${root("npm install -g --allow-scripts=$npmPackage $npmPackage")}"
        if (!installed) return "echo '→ installiere $label…' && $install && $run"
        return "$run || { $binary --version >/dev/null 2>&1 || { echo '→ $label startet nicht, installiere neu…' && $install && $run; }; }"
    }

    companion object {
        fun byId(id: String?): Agent? = entries.firstOrNull { it.id == id }
    }
}

object Shell {
    /** In einfache Anführungszeichen für sh; ' wird zu '\''. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
