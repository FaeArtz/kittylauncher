package art.faeartz.kittylauncher.agent

import art.faeartz.kittylauncher.ui.tr

/** Coding-Agents, die die Leiste ansprechen kann. Laufen im Arch, im Terminal. */
enum class Agent(val id: String, val label: String, val binary: String, val npmPackage: String, about: String,
    /** false: startet nur leer; die Frage geht dann über die Zwischenablage. */
    val takesPrompt: Boolean = true) {
    Claude("claude", "Claude Code", "claude", "@anthropic-ai/claude-code", "Anthropic, log in with a Claude account or API key"),
    OpenCode("opencode", "opencode", "opencode", "opencode-ai", "open source, many providers and local models"),
    Codex("codex", "Codex", "codex", "@openai/codex", "OpenAI, log in with a ChatGPT account or API key"),
    Copilot("copilot", "Copilot CLI", "copilot", "@github/copilot", "GitHub, log in with a GitHub account that has Copilot"),
    Gemini("gemini", "Gemini CLI", "gemini", "@google/gemini-cli", "Google, open source, log in with a Google account or API key"),
    Qwen("qwen", "Qwen Code", "qwen", "@qwen-code/qwen-code", "Alibaba, open source, Qwen account, API key or other providers"),
    Crush("crush", "Crush", "crush", "@charmland/crush", "Charm, many providers and local models. Can't take a first question, you paste it", takesPrompt = false);
    private val aboutEnglish = about
    val about: String get() = tr(aboutEnglish)

    /** Startbefehl mit erstem Prompt; leerer Prompt = einfach starten. */
    fun command(prompt: String): String {
        val p = prompt.trim()
        if (p.isEmpty() || !takesPrompt) return binary
        return when (this) {
            OpenCode -> "$binary --prompt ${Shell.quote(p)}"
            Copilot, Gemini, Qwen -> "$binary -i ${Shell.quote(p)}"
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
        return "$run || { $binary --version >/dev/null 2>&1 || echo '→ $label does not start. kittylauncher settings → agent: reinstall'; }"
    }

    companion object {
        fun byId(id: String?): Agent? = entries.firstOrNull { it.id == id }
    }
}

object Shell {
    /** In einfache Anführungszeichen für sh; ' wird zu '\''. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
