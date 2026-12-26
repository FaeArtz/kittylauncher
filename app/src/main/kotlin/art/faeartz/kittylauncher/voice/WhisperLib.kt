package art.faeartz.kittylauncher.voice

import java.io.File

/** Brücke zu native/speech. Zwei Bibliotheken: eine für jedes arm64, eine schnellere für Prozessoren mit dotprod + fp16. */
object WhisperLib {
    val loaded: Boolean by lazy {
        val features = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
        val names = if (fast(features)) listOf("kitty_speech_v82", "kitty_speech") else listOf("kitty_speech")
        names.any { runCatching { System.loadLibrary(it) }.isSuccess }
    }

    /** Alle Kerne müssen es können: der Prozess wandert zwischen kleinen und großen. */
    fun fast(cpuinfo: String): Boolean {
        val lines = cpuinfo.lines().filter { it.startsWith("Features") }.map { it.substringAfter(':').trim().split(' ') }
        return lines.isNotEmpty() && lines.all { "asimddp" in it && "asimdhp" in it && "fphp" in it }
    }

    /** 0 = Modell unlesbar. */
    external fun load(path: String): Long
    /** 16 kHz mono, [lang] "de" … oder "auto"; UTF-8 oder null (abgebrochen, Fehler). */
    external fun transcribe(handle: Long, pcm: FloatArray, lang: String, threads: Int): ByteArray?
    external fun cancel(handle: Long)
    external fun free(handle: Long)
}
