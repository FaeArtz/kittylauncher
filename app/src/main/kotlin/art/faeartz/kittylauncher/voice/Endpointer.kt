package art.faeartz.kittylauncher.voice

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Hört am Pegel, wann jemand spricht und wann der Satz zu Ende ist. Ohne das müsste man immer selbst stoppen,
 * und Whisper erfindet bei reiner Stille Wörter.
 */
class Endpointer(
    private val frameMs: Int = FRAME_MS,
    private val pauseMs: Int = 1400,
    private val giveUpMs: Int = 7000,
    private val maxMs: Int = 60_000,
) {
    enum class Verdict { GoOn, Finished, NothingSaid }

    private var noise = -1f
    private var loud = 0
    private var quietMs = 0
    private var totalMs = 0
    var spoke = false; private set
    /** 0–1 für die Anzeige. */
    var level = 0f; private set

    fun feed(frame: FloatArray, n: Int = frame.size): Verdict {
        var sum = 0.0
        for (i in 0 until n) sum += frame[i] * frame[i]
        val rms = sqrt(sum / n.coerceAtLeast(1)).toFloat()
        totalMs += frameMs
        // Grundrauschen: fällt sofort mit, steigt nur langsam (Sprache ist kein Rauschen)
        noise = if (noise < 0f || rms < noise) rms else (noise * 1.004f).coerceAtMost(0.05f)
        val threshold = max(0.004f, noise * 3f)
        level = (rms / 0.12f).coerceIn(0f, 1f)
        if (rms > threshold) {
            loud++
            quietMs = 0
            // Ein Klick aufs Mikrofon ist noch keine Sprache
            if (loud * frameMs >= 120) spoke = true
        } else {
            loud = 0
            quietMs += frameMs
        }
        return when {
            spoke && quietMs >= pauseMs -> Verdict.Finished
            totalMs >= maxMs -> if (spoke) Verdict.Finished else Verdict.NothingSaid
            !spoke && totalMs >= giveUpMs -> Verdict.NothingSaid
            else -> Verdict.GoOn
        }
    }

    companion object { const val FRAME_MS = 30 }
}
