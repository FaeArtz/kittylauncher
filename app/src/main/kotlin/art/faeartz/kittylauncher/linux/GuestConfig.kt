package art.faeartz.kittylauncher.linux

/** Textänderungen am frisch entpackten Rootfs, als reine Funktionen (testbar). */
object GuestConfig {
    /**
     * pacman will Rechte abgeben und nutzt Landlock für Downloads: beides geht unter proot nicht.
     * Der Low-Speed-Timeout bricht große Pakete auf langsamem Mobilfunk immer wieder ab.
     */
    fun pacmanConf(original: String): String =
        original
            .replace(Regex("(?m)^#?\\s*(DownloadUser|DisableSandbox|DisableDownloadTimeout|CheckSpace)\\b.*\\n"), "")
            .replaceFirst("[options]", "[options]\nDisableSandbox\nDisableDownloadTimeout")

    /** Öffentliche Resolver; Androids eigener DNS ist für Apps nicht über /etc erreichbar. */
    fun resolvConf(): String = "nameserver 9.9.9.9\nnameserver 1.1.1.1\nnameserver 2620:fe::fe\n"

    fun hosts(): String = "127.0.0.1 localhost\n::1 localhost\n"

    /** Leere machine-id füllt sonst systemd beim ersten Boot, und der kommt unter proot nie. */
    fun machineId(current: String?, random: () -> String): String? =
        if (current.isNullOrBlank()) random() + "\n" else null
}
