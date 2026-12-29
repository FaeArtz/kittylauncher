package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.ui.tr

enum class Sudo { NOPASS, PASS, NONE }

/**
 * Was beim Einrichten gewählt wurde. Das Passwort lebt nur im Speicher (nie in Einstellungen oder Logs)
 * und geht per stdin an chpasswd, nicht über die Befehlszeile.
 */
data class SetupChoice(
    /** null = als root arbeiten. */
    val user: String? = null,
    val sudo: Sudo = Sudo.NOPASS,
    val password: String = "",
    val packages: Set<String> = emptySet(),
) {
    /** null, wenn alles passt; sonst was fehlt, so wie es auf der Seite steht. */
    fun problem(repeat: String, taken: Set<String> = emptySet()): String? = when {
        user == null -> null
        user.isEmpty() -> EMPTY_NAME
        !validName(user) -> tr("name: lowercase letters, digits, _ and -, starting with a letter or _, 32 at most")
        user in RESERVED || user in taken -> tr("the system already uses that name (as an account or group)")
        sudo == Sudo.PASS && password.length < 4 -> tr("password: at least 4 characters")
        sudo == Sudo.PASS && password != repeat -> tr("the passwords don't match")
        else -> null
    }

    /** Paket sudo kommt nur dazu, wenn ein Benutzer sudo haben soll. */
    val extraPackages: Set<String> get() = if (user != null && sudo != Sudo.NONE) setOf("sudo") else emptySet()

    /** Skript (als root im Gast), das den Benutzer anlegt; leer für root. Passwort kommt über stdin. */
    fun userScript(): String {
        val u = user ?: return ""
        val lines = mutableListOf(
            "set -e",
            "id $u >/dev/null 2>&1 || useradd -m -G wheel -s /bin/bash $u",
        )
        when (sudo) {
            Sudo.NOPASS -> lines += "echo '$u ALL=(ALL:ALL) NOPASSWD: ALL' > /etc/sudoers.d/10-kittylauncher"
            Sudo.PASS -> {
                // IFS= : Leerzeichen am Rand gehören zum Passwort
                lines += "IFS= read -r pw; printf '%s:%s\\n' $u \"\$pw\" | chpasswd"
                lines += "echo '$u ALL=(ALL:ALL) ALL' > /etc/sudoers.d/10-kittylauncher"
            }
            Sudo.NONE -> lines += "rm -f /etc/sudoers.d/10-kittylauncher"
        }
        if (sudo != Sudo.NONE) lines += "chmod 440 /etc/sudoers.d/10-kittylauncher"
        // Merken für Terminal, Apps und Widgets (Proot.user)
        lines += "mkdir -p /var/lib/kittylauncher && echo $u > /var/lib/kittylauncher/user"
        return lines.joinToString("\n")
    }

    companion object {
        /** Noch nichts getippt: kein Fehler, nur ein Hinweis. */
        val EMPTY_NAME get() = tr("enter a name")
        private val NAME = Regex("^[a-z_][a-z0-9_-]{0,31}$")
        /** Konten und Gruppen im Arch-ARM-Image (Stand 08/2026) plus unser Bau-Benutzer; [taken] ergänzt den echten Stand. */
        private val RESERVED = setOf(
            "adm", "alarm", "alpm", "audio", "bin", "clock", "daemon", "dbus", "dhcpcd", "disk", "empower", "floppy", "ftp",
            "games", "http", "input", "kmem", "kvm", "lock", "log", "lp", "mail", "mem", "network", "nobody", "optical",
            "power", "proc", "render", "rfkill", "root", "scanner", "sgx", "smmsp", "storage", "sys", "systemd-coredump",
            "systemd-imds", "systemd-journal", "systemd-journal-remote", "systemd-network", "systemd-oom", "systemd-resolve",
            "systemd-timesync", "tss", "tty", "users", "utmp", "uucp", "uuidd", "video", "wheel", "kitty-aur",
        )

        /** Namen aus /etc/passwd und /etc/group im Rootfs, falls schon entpackt. */
        fun takenNames(rootfs: java.io.File): Set<String> = listOf("etc/passwd", "etc/group").flatMap { f ->
            runCatching { java.io.File(rootfs, f).readLines().mapNotNull { it.substringBefore(':').takeIf(String::isNotBlank) } }.getOrDefault(emptyList())
        }.toSet()
        fun validName(name: String) = NAME.matches(name)
    }
}
