package art.faeartz.kittylauncher.linux

import java.io.File
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Echte Werte für die /proc-Dateien, die Android sperrt ([FakeProc] liefert nur den Rahmen).
 *
 * - CPU-Last pro Kern: aus den Leerlaufzeiten in /sys/devices/system/cpu/cpuN/cpuidle/stateK/time (µs),
 *   die Apps lesen dürfen. Busy = verstrichene Zeit minus Leerlauf. Aufteilen in user/system geht
 *   so nicht, alles steht unter "user".
 * - uptime: Androids Uhr seit Gerätestart.
 * - loadavg: der Kernel zählt lauffähige Prozesse, das sehen wir nicht; wir nehmen die Summe der
 *   ausgelasteten Kerne und glätten sie mit denselben Faktoren wie der Kernel (1, 5, 15 Minuten).
 * - net/dev: Summe über alle Schnittstellen aus Androids TrafficStats.
 *
 * Gezählt wird in Jiffies (USER_HZ = 100), wie /proc/stat es tut.
 */
class LiveProc(private val cpus: Int) {
    /** Stand pro Kern in Jiffies; wächst nur, wie beim Kernel. */
    private val busy = LongArray(cpus)
    private val idle = LongArray(cpus)
    private val lastIdleUs = LongArray(cpus) { -1 }
    private var lastUptime = -1.0
    private val load = DoubleArray(3)
    private var loadStarted = false

    /**
     * Ein Schritt mit neuen Messwerten. [idleUs]: Summe der cpuidle-Zeiten pro Kern (null = nicht lesbar),
     * [online]: Kern an. Liefert die Auslastung pro Kern in diesem Schritt (0..1).
     */
    fun step(uptimeSec: Double, idleUs: List<Long?>, online: List<Boolean>): List<Double> {
        val first = lastUptime < 0
        val wallJ = if (first) (uptimeSec * HZ).toLong() else ((uptimeSec - lastUptime) * HZ).toLong().coerceAtLeast(0)
        val usage = MutableList(cpus) { 0.0 }
        for (c in 0 until cpus) {
            val now = idleUs.getOrNull(c)
            val on = online.getOrElse(c) { true }
            val idleJ: Long = when {
                // Ausgeschalteter Kern: steht still, zählt als Leerlauf
                !on -> wallJ
                now == null -> wallJ
                first -> (now / US_PER_JIFFY).coerceIn(0, wallJ)
                lastIdleUs[c] < 0 -> wallJ
                // Leerlaufzähler laufen nach (sie wachsen erst beim Aufwachen): auf den Zeitraum begrenzen
                else -> ((now - lastIdleUs[c]).coerceAtLeast(0) / US_PER_JIFFY).coerceIn(0, wallJ)
            }
            if (now != null) lastIdleUs[c] = now
            idle[c] += idleJ
            busy[c] += wallJ - idleJ
            usage[c] = if (wallJ > 0) (wallJ - idleJ).toDouble() / wallJ else 0.0
        }
        if (!first) updateLoad(usage.sum(), uptimeSec - lastUptime)
        lastUptime = uptimeSec
        return usage
    }

    private fun updateLoad(running: Double, dtSec: Double) {
        if (!loadStarted) {
            load.fill(running)
            loadStarted = true
            return
        }
        for ((i, minutes) in listOf(1, 5, 15).withIndex()) {
            val e = exp(-dtSec / (minutes * 60.0))
            load[i] = load[i] * e + running * (1 - e)
        }
    }

    fun stat(): String = buildString {
        val b = busy.sum()
        val i = idle.sum()
        append("cpu  $b 0 0 $i 0 0 0 0 0 0\n")
        for (c in 0 until cpus) append("cpu$c ${busy[c]} 0 0 ${idle[c]} 0 0 0 0 0 0\n")
        append("intr 0\nctxt 0\nbtime ${(System.currentTimeMillis() / 1000 - (lastUptime.coerceAtLeast(0.0))).toLong()}\n")
        append("processes 0\nprocs_running ${load[0].roundToInt().coerceAtLeast(1)}\nprocs_blocked 0\nsoftirq 0 0 0 0 0 0 0 0 0 0 0\n")
    }

    fun uptime(): String = "%.2f %.2f\n".format(java.util.Locale.ROOT, lastUptime.coerceAtLeast(0.0), idle.sum() / HZ.toDouble())

    fun loadavg(tasks: Int): String =
        "%.2f %.2f %.2f %d/%d 0\n".format(java.util.Locale.ROOT, load[0], load[1], load[2],
            load[0].roundToInt().coerceIn(1, tasks.coerceAtLeast(1)), tasks.coerceAtLeast(1))

    /** Zähler einer Schnittstelle. */
    data class Net(val rxBytes: Long, val rxPackets: Long, val txBytes: Long, val txPackets: Long) {
        operator fun minus(o: Net) = Net(
            (rxBytes - o.rxBytes).coerceAtLeast(0), (rxPackets - o.rxPackets).coerceAtLeast(0),
            (txBytes - o.txBytes).coerceAtLeast(0), (txPackets - o.txPackets).coerceAtLeast(0),
        )
    }

    companion object {
        const val HZ = 100
        /** Diese Dateien schreibt LiveProc; FakeProc legt sie nur einmal an. */
        val FILES = setOf("stat", "uptime", "loadavg", "net/dev", "diskstats")
        private const val US_PER_JIFFY = 1_000_000L / HZ

        private val MOBILE = Regex("^(rmnet|ccmni|seth|pdp|v4-rmnet|rev_rmnet|wwan).*")

        /**
         * Android nennt Apps nur Summen: alles und Mobilfunk. Mobilfunk geht an die erste Mobilfunk-
         * Schnittstelle, der Rest an die erste andere (meist wlan0). Weitere Schnittstellen stehen bei 0.
         */
        fun splitNet(names: List<String>, total: Net, mobile: Net): Map<String, Net> {
            val zero = Net(0, 0, 0, 0)
            val out = LinkedHashMap<String, Net>()
            val m = names.firstOrNull { MOBILE.matches(it) }
            val other = names.filter { !MOBILE.matches(it) }.let { o -> o.firstOrNull { it.startsWith("wlan") } ?: o.firstOrNull() }
            for (n in names) out[n] = when (n) {
                m -> mobile
                other -> total - mobile
                else -> zero
            }
            return out
        }

        fun netDev(ifaces: Map<String, Net>): String = buildString {
            append("Inter-|   Receive                                                |  Transmit\n")
            append(" face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed\n")
            append("    lo:       0       0    0    0    0     0          0         0        0       0    0    0    0     0       0          0\n")
            for ((n, c) in ifaces) append("%6s: %d %d 0 0 0 0 0 0 %d %d 0 0 0 0 0 0\n".format(n, c.rxBytes, c.rxPackets, c.txBytes, c.txPackets))
        }
    }
}

/**
 * Schreibt die echten Werte jede Sekunde in [procDir], solange [start] läuft. Atomar per Umbenennen,
 * damit ein Programm nie eine halbe Datei liest (proot öffnet bei jedem Zugriff den Pfad neu).
 */
class LiveProcWriter(private val procDir: File, private val sysDir: File, private val cpus: Int, private val uptime: () -> Double) {
    private val live = LiveProc(cpus)
    private val disk = DiskIo()
    @Volatile private var thread: Thread? = null

    private fun idleUs(cpu: Int): Long? {
        val dir = File("/sys/devices/system/cpu/cpu$cpu/cpuidle")
        val states = dir.listFiles { f -> f.name.startsWith("state") } ?: return null
        var sum = 0L
        var any = false
        for (s in states) {
            val v = runCatching { File(s, "time").readText().trim().toLong() }.getOrNull() ?: continue
            sum += v
            any = true
        }
        return if (any) sum else null
    }

    private fun online(cpu: Int): Boolean =
        runCatching { File("/sys/devices/system/cpu/cpu$cpu/online").readText().trim() != "0" }.getOrDefault(true)

    @Synchronized
    fun refresh() {
        live.step(uptime(), (0 until cpus).map(::idleUs), (0 until cpus).map(::online))
        val tasks = File("/proc").list()?.count { it.all(Char::isDigit) } ?: 1
        write("stat", live.stat())
        write("uptime", live.uptime())
        write("loadavg", live.loadavg(tasks))
        runCatching { writeNet() }
        runCatching { writeDisk() }
    }

    /** /proc/net/dev und /sys/class/net/<name>/statistics (btop liest letzteres), beides gesperrt. */
    private fun writeNet() {
        fun v(f: () -> Long) = f().coerceAtLeast(0)
        val total = LiveProc.Net(v(android.net.TrafficStats::getTotalRxBytes), v(android.net.TrafficStats::getTotalRxPackets),
            v(android.net.TrafficStats::getTotalTxBytes), v(android.net.TrafficStats::getTotalTxPackets))
        val mobile = LiveProc.Net(v(android.net.TrafficStats::getMobileRxBytes), v(android.net.TrafficStats::getMobileRxPackets),
            v(android.net.TrafficStats::getMobileTxBytes), v(android.net.TrafficStats::getMobileTxPackets))
        val names = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }.map { it.name }.distinct()
        val ifaces = LiveProc.splitNet(names, total, mobile)
        write("net/dev", LiveProc.netDev(ifaces))
        val net = File(sysDir, "class/net")
        net.listFiles()?.filter { it.name !in ifaces && it.name != "lo" }?.forEach { art.faeartz.kittylauncher.files.Trees.delete(it) }
        for ((n, c) in ifaces + ("lo" to LiveProc.Net(0, 0, 0, 0))) {
            val d = File(net, n)
            File(d, "statistics").mkdirs()
            writeAbs(File(d, "operstate"), "up\n")
            writeAbs(File(d, "statistics/rx_bytes"), "${c.rxBytes}\n")
            writeAbs(File(d, "statistics/tx_bytes"), "${c.txBytes}\n")
            writeAbs(File(d, "statistics/rx_packets"), "${c.rxPackets}\n")
            writeAbs(File(d, "statistics/tx_packets"), "${c.txPackets}\n")
        }
    }

    private fun writeDisk() {
        disk.step(DiskIo.ownProcesses())
        write("diskstats", DiskIo.diskstats(disk.stat()))
        writeAbs(File(sysDir, "block/${DiskIo.DEVICE}/stat"), disk.stat() + "\n")
    }

    private fun write(name: String, text: String) = writeAbs(File(procDir, name), text)

    private fun writeAbs(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        runCatching {
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        }
    }

    fun start() {
        if (thread != null) return
        thread = Thread({
            while (!Thread.currentThread().isInterrupted) {
                refresh()
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            }
        }, "live-proc").apply { isDaemon = true; start() }
    }

    fun stop() {
        thread?.interrupt()
        thread = null
    }
}
