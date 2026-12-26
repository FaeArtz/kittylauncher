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
 * Schreibt kleine Dateien nur, wenn sich ihr Inhalt geändert hat. Atomar per Umbenennen, damit ein Programm nie
 * eine halbe Datei liest (proot öffnet bei jedem Zugriff den Pfad neu).
 */
class ChangedFiles {
    private val last = HashMap<File, String>()

    /** Liefert, ob geschrieben wurde. */
    fun write(f: File, text: String): Boolean {
        val before = last[f]
        if (before == text) return false
        if (before == null) f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        val ok = runCatching {
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        }.isSuccess
        if (ok) last[f] = text else last.remove(f)
        return ok
    }

    /** [dir] wird gelöscht: beim nächsten Mal alles darin neu schreiben. */
    fun forget(dir: File) { last.keys.removeAll { it.startsWith(dir) } }

    /** Alles neu schreiben, falls inzwischen jemand Dateien entfernt hat. */
    fun forgetAll() = last.clear()
}

/**
 * Eine Zahl aus /sys, immer wieder gelesen: die Datei bleibt offen, gelesen wird ab Anfang in denselben Puffer.
 * Jede Sekunde alles neu zu öffnen, kostete mehr als das Rechnen und hielt die Speicherbereinigung wach.
 */
class SysNumber(private val file: File) {
    private var open: java.io.RandomAccessFile? = null
    private val buf = ByteArray(32)

    /** -1 = nicht lesbar. */
    fun read(): Long = try {
        val f = open ?: java.io.RandomAccessFile(file, "r").also { open = it }
        f.seek(0)
        number(buf, f.read(buf))
    } catch (_: java.io.IOException) {
        close()
        -1
    }

    fun close() {
        runCatching { open?.close() }
        open = null
    }

    companion object {
        /** Ziffern am Anfang von [b]; -1, wenn dort keine stehen. */
        fun number(b: ByteArray, n: Int): Long {
            var v = 0L
            var i = 0
            while (i < n && b[i] in '0'.code..'9'.code) v = v * 10 + (b[i++] - '0'.code)
            return if (i == 0) -1 else v
        }
    }
}

/**
 * Schreibt die echten Werte in [procDir], solange [start] läuft: jede Sekunde, wenn der Launcher zu sehen ist,
 * sonst alle [HIDDEN_MS]. Die Zähler wachsen nur, darum geht dazwischen nichts verloren.
 */
class LiveProcWriter(private val procDir: File, private val sysDir: File, private val cpus: Int, private val uptime: () -> Double) {
    private val live = LiveProc(cpus)
    private val disk = DiskIo()
    private val files = ChangedFiles()
    @Volatile private var thread: Thread? = null

    private val idleTimes: List<List<SysNumber>> by lazy {
        (0 until cpus).map { cpu ->
            File("/sys/devices/system/cpu/cpu$cpu/cpuidle").listFiles { f -> f.name.startsWith("state") }.orEmpty().map { SysNumber(File(it, "time")) }
        }
    }
    private val onlineFlags by lazy { (0 until cpus).map { SysNumber(File("/sys/devices/system/cpu/cpu$it/online")) } }

    private fun idleUs(cpu: Int): Long? {
        var sum = 0L
        var any = false
        for (s in idleTimes[cpu]) {
            val v = s.read()
            if (v >= 0) { sum += v; any = true }
        }
        return if (any) sum else null
    }

    /** Aktive Schnittstellen. Danach zu fragen ist teuer (Handys haben über 40), darum nur ab und zu. */
    private var names = emptyList<String>()
    private var namesAt = Double.NEGATIVE_INFINITY

    /** [all]: auch schreiben, was sich nicht geändert hat. */
    @Synchronized
    fun refresh(all: Boolean = false) {
        if (all) { files.forgetAll(); namesAt = Double.NEGATIVE_INFINITY }
        val now = uptime()
        live.step(now, (0 until cpus).map(::idleUs), (0 until cpus).map { onlineFlags[it].read() != 0L })
        val pids = File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }
        write("stat", live.stat())
        write("uptime", live.uptime())
        write("loadavg", live.loadavg(pids.size.coerceAtLeast(1)))
        runCatching { writeNet(now) }
        runCatching { writeDisk(pids) }
    }

    /** /proc/net/dev und /sys/class/net/<name>/statistics (btop liest letzteres), beides gesperrt. */
    private fun writeNet(now: Double) {
        fun v(f: () -> Long) = f().coerceAtLeast(0)
        val total = LiveProc.Net(v(android.net.TrafficStats::getTotalRxBytes), v(android.net.TrafficStats::getTotalRxPackets),
            v(android.net.TrafficStats::getTotalTxBytes), v(android.net.TrafficStats::getTotalTxPackets))
        val mobile = LiveProc.Net(v(android.net.TrafficStats::getMobileRxBytes), v(android.net.TrafficStats::getMobileRxPackets),
            v(android.net.TrafficStats::getMobileTxBytes), v(android.net.TrafficStats::getMobileTxPackets))
        val net = File(sysDir, "class/net")
        if (now - namesAt >= NAMES_SEC) {
            names = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }.map { it.name }.distinct()
            namesAt = now
            net.listFiles()?.filter { it.name !in names && it.name != "lo" }?.forEach { files.forget(it); art.faeartz.kittylauncher.files.Trees.delete(it) }
        }
        val ifaces = LiveProc.splitNet(names, total, mobile)
        write("net/dev", LiveProc.netDev(ifaces))
        for ((n, c) in ifaces + ("lo" to LiveProc.Net(0, 0, 0, 0))) {
            val d = File(net, n)
            files.write(File(d, "operstate"), "up\n")
            files.write(File(d, "statistics/rx_bytes"), "${c.rxBytes}\n")
            files.write(File(d, "statistics/tx_bytes"), "${c.txBytes}\n")
            files.write(File(d, "statistics/rx_packets"), "${c.rxPackets}\n")
            files.write(File(d, "statistics/tx_packets"), "${c.txPackets}\n")
        }
    }

    private fun writeDisk(pids: List<Int>) {
        disk.step(DiskIo.ownProcesses(pids))
        write("diskstats", DiskIo.diskstats(disk.stat()))
        files.write(File(sysDir, "block/${DiskIo.DEVICE}/stat"), disk.stat() + "\n")
    }

    private fun write(name: String, text: String) = files.write(File(procDir, name), text)

    fun start() {
        if (thread != null) return
        thread = Thread({
            try {
                while (true) {
                    refresh()
                    pause()
                }
            } catch (_: InterruptedException) {}
        }, "live-proc").apply { isDaemon = true; start() }
    }

    fun stop() {
        thread?.interrupt()
        thread = null
    }

    companion object {
        private const val SHOWN_MS = 1_000L
        private const val HIDDEN_MS = 10_000L
        private const val NAMES_SEC = 10.0
        private val lock = Object()
        private var shown = false

        /** Ob gerade ein Fenster des Launchers zu sehen ist. Beim Zurückkommen sind sofort frische Werte da. */
        fun setShown(now: Boolean) = synchronized(lock) {
            if (shown != now) { shown = now; if (now) lock.notifyAll() }
        }

        private fun pause() = synchronized(lock) { lock.wait(if (shown) SHOWN_MS else HIDDEN_MS) }
    }
}
