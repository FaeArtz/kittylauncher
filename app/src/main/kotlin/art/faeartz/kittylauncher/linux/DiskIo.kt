package art.faeartz.kittylauncher.linux

import java.io.File

/**
 * Lese- und Schreibmengen für btop, iostat & Co. Die Zähler des Geräts (/proc/diskstats, /sys/block) sperrt Android,
 * lesbar ist nur, was die eigenen Prozesse übertragen haben (/proc/<pid>/io). Gezeigt wird darum, was Linux und
 * kittylauncher selbst lesen und schreiben, nicht das ganze Handy. Wie lange der Speicher beschäftigt war, weiß
 * hier niemand, das bleibt 0.
 */
class DiskIo {
    private var last = emptyMap<Int, Pair<Long, Long>>()
    var read = 0L; private set
    var written = 0L; private set

    /** [now]: PID → gelesene und geschriebene Bytes seit Prozessstart. Beendete Prozesse ziehen nichts wieder ab. */
    fun step(now: Map<Int, Pair<Long, Long>>) {
        for ((pid, v) in now) {
            // Kleiner als vorher: die PID gehört jetzt einem neuen Prozess
            val old = last[pid]?.takeIf { it.first <= v.first && it.second <= v.second } ?: (0L to 0L)
            read += v.first - old.first
            written += v.second - old.second
        }
        last = now
    }

    /** Format von /sys/block/<gerät>/stat: Sektoren zu 512 Bytes an dritter und siebter Stelle. */
    fun stat(): String = "0 0 ${read / 512} 0 0 0 ${written / 512} 0 0 0 0"

    companion object {
        /** So heißt der Handyspeicher im Gast. */
        const val DEVICE = "phone"
        /** Ersatz für /etc/mtab: ein Laufwerk, das Rootfs. Größe und Belegung fragen Programme selbst ab (statvfs). */
        const val MTAB = "/dev/block/$DEVICE / ext4 rw,relatime 0 0\n"

        /** Ergänzt /etc/fstab um das Rootfs, wenn nichts darin steht: btop zeigt ab Werk nur, was dort eingetragen ist. Null = lassen. */
        fun fstab(now: String): String? =
            if (now.lineSequence().any { it.isNotBlank() && !it.trimStart().startsWith("#") }) null
            else now.trimEnd('\n').let { if (it.isEmpty()) "" else "$it\n" } + MTAB

        fun diskstats(stat: String) = " 259       0 $DEVICE $stat\n"

        /** read_bytes und write_bytes aus /proc/<pid>/io. */
        fun parse(io: String): Pair<Long, Long>? {
            fun field(name: String) = io.lineSequence().firstOrNull { it.startsWith("$name:") }?.substringAfter(':')?.trim()?.toLongOrNull()
            return (field("read_bytes") ?: return null) to (field("write_bytes") ?: return null)
        }

        fun ownProcesses(proc: File = File("/proc")): Map<Int, Pair<Long, Long>> = buildMap {
            for (name in proc.list().orEmpty()) {
                val pid = name.toIntOrNull() ?: continue
                runCatching { parse(File(proc, "$name/io").readText()) }.getOrNull()?.let { put(pid, it) }
            }
        }
    }
}
