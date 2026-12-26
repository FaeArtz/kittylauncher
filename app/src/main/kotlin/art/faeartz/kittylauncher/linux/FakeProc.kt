package art.faeartz.kittylauncher.linux

import java.io.File

/**
 * Ersatz für /proc-Einträge, die Android Apps nicht lesen lässt (SELinux). Ohne sie brechen btop
 * ("Failed to parse /proc/stat"), uptime, free, ps & Co. ab. Wie bei proot-distro: feste, plausible
 * Werte; CPU-Last bleibt darum bei 0. Eingebunden wird nur, was auf dem Gerät wirklich gesperrt ist.
 */
object FakeProc {
    /** Gast-Pfad unter /proc → Inhalt. */
    fun files(cpus: Int, uptimeSec: Double, kernel: String): Map<String, String> = mapOf(
        "stat" to stat(cpus),
        "loadavg" to "0.12 0.07 0.02 2/165 765\n",
        "uptime" to "%.2f %.2f\n".format(java.util.Locale.ROOT, uptimeSec, uptimeSec * cpus * 0.9),
        "version" to "Linux version $kernel (kittylauncher@android) (clang) #1 SMP PREEMPT\n",
        "vmstat" to VMSTAT,
        "diskstats" to DiskIo.diskstats(DiskIo().stat()),
        // btop zeigt ohne diese Liste gar keine Laufwerke
        "filesystems" to "nodev\tsysfs\nnodev\ttmpfs\nnodev\tproc\n\text4\n\tf2fs\n\tvfat\n",
        "net/dev" to NET_DEV,
        "sys/kernel/cap_last_cap" to "40\n",
        "sys/fs/inotify/max_user_watches" to "4096\n",
        "sys/kernel/pid_max" to "32768\n",
    )

    /** Eine Zeile pro CPU, wie der Kernel sie schreibt: user nice system idle iowait irq softirq steal guest guest_nice. */
    fun stat(cpus: Int): String = buildString {
        val n = cpus.coerceAtLeast(1)
        append("cpu  ${1957 * n} 0 ${2178 * n} ${94612 * n} 0 0 0 0 0 0\n")
        repeat(n) { append("cpu$it 1957 0 2178 94612 0 0 0 0 0 0\n") }
        append("intr 1\nctxt 1\nbtime 0\nprocesses 1\nprocs_running 1\nprocs_blocked 0\nsoftirq 0 0 0 0 0 0 0 0 0 0 0\n")
    }

    /** Kann diese App die echte Datei lesen? Nur dann bleibt sie, wie sie ist. */
    fun readable(path: String): Boolean = runCatching { File(path).inputStream().use { it.read() }; true }.getOrDefault(false)

    private const val NET_DEV = "Inter-|   Receive                                                |  Transmit\n" +
        " face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed\n" +
        "    lo:       0       0    0    0    0     0          0         0        0       0    0    0    0     0       0          0\n"

    private val VMSTAT = listOf(
        "nr_free_pages 146031", "nr_zone_inactive_anon 196744", "nr_zone_active_anon 301503",
        "nr_zone_inactive_file 2457066", "nr_zone_active_file 729742", "nr_mlock 0", "nr_bounce 0",
        "pgpgin 0", "pgpgout 0", "pswpin 0", "pswpout 0", "pgfault 0", "pgmajfault 0",
    ).joinToString("\n", postfix = "\n")
}
