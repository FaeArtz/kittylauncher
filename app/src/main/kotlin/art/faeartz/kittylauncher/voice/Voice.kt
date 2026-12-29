package art.faeartz.kittylauncher.voice

import art.faeartz.kittylauncher.ui.tr
import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import art.faeartz.kittylauncher.KittyApp
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sprechen statt tippen: entweder über die Spracherkennung des Handys (Google, Samsung …) oder mit Whisper
 * ganz ohne Netz. Hört nur zwischen [start] und Satzende bzw. [stop] zu. Alles hier im Main-Thread aufrufen.
 */
class Voice(private val app: KittyApp) {
    enum class State { Idle, Listening, Thinking }

    var state by mutableStateOf(State.Idle); private set
    var level by mutableFloatStateOf(0f); private set
    /** Was bisher verstanden wurde (nur beim Handy live). */
    var partial by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set

    val models by lazy { Models(app, app.scope) }
    private val main = Handler(Looper.getMainLooper())
    private var onText: (String) -> Unit = {}
    /** Zählt Aufnahmen: Nachzügler einer abgebrochenen dürfen nichts mehr melden. */
    private val run = AtomicInteger()

    val offline get() = app.prefs.voiceEngine == OFFLINE
    val phoneAvailable get() = SpeechRecognizer.isRecognitionAvailable(app)
    /** Null = kann losgehen, sonst was fehlt. */
    fun missing(): String? = when {
        offline && model() == null -> tr("download a speech model first: settings → microphone")
        offline && !WhisperLib.loaded -> tr("offline recognition does not run on this phone")
        !offline && !phoneAvailable -> tr("this phone has no speech recognition. settings → microphone has one that works offline")
        else -> null
    }

    private fun model(): Model? = models.installed.let { have -> Model.byId(app.prefs.voiceModel)?.takeIf { it in have } ?: have.firstOrNull() }

    /** Mikrofon-Erlaubnis muss da sein. */
    fun start(done: (String) -> Unit) {
        cancel()
        error = missing()
        if (error != null) return
        onText = done
        partial = ""; level = 0f
        state = State.Listening
        val id = run.incrementAndGet()
        if (offline) record(id, model()!!) else recognize(id)
    }

    /** Fertig gesprochen, jetzt auswerten. */
    fun stop() {
        if (state != State.Listening) return
        if (offline) stopRequested = true
        else {
            recognizer?.stopListening()
            // Manche Erkenner melden sich nach dem Stoppen nie wieder
            val id = run.get()
            main.postDelayed({ if (run.get() == id) finish(id, partial, tr("speech recognition did not answer")) }, 12_000)
        }
        state = State.Thinking
    }

    fun cancel() {
        run.incrementAndGet()
        recognizer?.destroy(); recognizer = null
        if (busy) WhisperLib.cancel(handle)
        state = State.Idle; level = 0f; partial = ""
    }

    fun clearError() { error = null }

    private fun finish(id: Int, text: String?, problem: String? = null) = main.post {
        if (run.get() != id) return@post
        run.incrementAndGet()
        recognizer?.destroy(); recognizer = null
        state = State.Idle; level = 0f; partial = ""
        val t = text?.let(::clean).orEmpty()
        if (t.isNotEmpty()) onText(t) else error = problem ?: tr("i did not hear anything")
    }

    // ---- Spracherkennung des Handys ----

    private var recognizer: SpeechRecognizer? = null

    private fun recognize(id: Int) {
        val r = SpeechRecognizer.createSpeechRecognizer(app)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            override fun onRmsChanged(db: Float) { if (run.get() == id) level = ((db + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onPartialResults(b: Bundle?) { if (run.get() == id) best(b)?.takeIf { it.isNotBlank() }?.let { partial = it } }
            override fun onEndOfSpeech() { if (run.get() == id && state == State.Listening) state = State.Thinking }
            // Manche Erkenner liefern am Ende nichts mehr, obwohl sie live schon etwas verstanden hatten
            override fun onResults(b: Bundle?) { finish(id, best(b)?.ifBlank { null } ?: partial) }
            override fun onError(code: Int) { finish(id, partial, problem(code)) }
            override fun onReadyForSpeech(b: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
        language()?.let { intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        runCatching { r.startListening(intent) }.onFailure { finish(id, null, tr("speech recognition does not start: {}", it.message)) }
    }

    private fun problem(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> tr("i did not hear anything")
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> tr("your phone's recognition needs internet. settings → microphone has one that works offline")
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> tr("microphone permission missing")
        SpeechRecognizer.ERROR_AUDIO -> tr("the microphone is busy")
        12, 13 -> tr("your phone's recognition does not have this language") // ERROR_LANGUAGE_NOT_SUPPORTED / _UNAVAILABLE, ab API 31
        else -> tr("speech recognition failed (error {})", code)
    }

    // ---- Whisper ----

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "voice").apply { isDaemon = true } }
    @Volatile private var stopRequested = false
    // Geladen, benutzt und freigegeben wird nur im worker; der Main-Thread liest bloß für cancel()
    @Volatile private var handle = 0L
    private var handleModel: Model? = null
    @Volatile private var busy = false
    private val unload = Runnable { worker.execute { free() } }

    private fun record(id: Int, model: Model) {
        stopRequested = false
        main.removeCallbacks(unload)
        val lang = language()?.substringBefore('-') ?: "auto"
        worker.execute {
            try { listen(id, model, lang) }
            finally {
                // Das Modell belegt mehrere hundert MB: nur kurz für den nächsten Satz behalten, auch wenn diesmal
                // nichts gesagt oder abgebrochen wurde
                main.removeCallbacks(unload)
                if (handle != 0L) main.postDelayed(unload, 90_000)
            }
        }
    }

    /** Aufnehmen und auswerten, im worker. */
    @SuppressLint("MissingPermission")
    private fun listen(id: Int, model: Model, lang: String) {
        val alive = { run.get() == id }
        if (!alive()) return
        val frame = FloatArray(RATE / 1000 * Endpointer.FRAME_MS)
        val rec = runCatching {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, frame.size * 4 * 16))
        }.getOrNull()
        if (rec?.state != AudioRecord.STATE_INITIALIZED) { rec?.release(); finish(id, null, tr("the microphone is busy")); return }
        var pcm = FloatArray(RATE * 10)
        var n = 0
        val ears = Endpointer()
        var verdict = Endpointer.Verdict.GoOn
        try {
            rec.startRecording()
            while (alive() && !stopRequested && verdict == Endpointer.Verdict.GoOn) {
                val got = rec.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (got <= 0) break
                if (n + got > pcm.size) pcm = pcm.copyOf(pcm.size * 2)
                frame.copyInto(pcm, n, 0, got); n += got
                verdict = ears.feed(frame, got)
                val l = ears.level
                main.post { if (alive()) level = l }
            }
        } finally { runCatching { rec.stop() }; rec.release() }
        if (!alive()) return
        if (!ears.spoke) { finish(id, null); return }
        main.post { if (alive()) state = State.Thinking }
        val text = runCatching { transcribe(model, pcm.copyOf(n), lang, alive) }.getOrNull()
        finish(id, text, tr("i could not make that out"))
    }

    private fun transcribe(model: Model, pcm: FloatArray, lang: String, alive: () -> Boolean): String? {
        if (handleModel != model) { free(); handle = WhisperLib.load(models.file(model).path); handleModel = model.takeIf { handle != 0L } }
        if (handle == 0L) return null
        // Die kleinen Kerne bremsen mehr, als sie helfen
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        busy = true
        try { return if (alive()) WhisperLib.transcribe(handle, pcm, lang, threads)?.toString(Charsets.UTF_8) else null }
        finally { busy = false }
    }

    private fun free() {
        if (handle != 0L) WhisperLib.free(handle)
        handle = 0; handleModel = null
    }

    /** Sprachkennung wie "de-DE", null = selbst erkennen. */
    private fun language(): String? = when (val l = app.prefs.voiceLanguage) {
        "" -> java.util.Locale.getDefault().toLanguageTag()
        DETECT -> null
        else -> l
    }

    companion object {
        const val PHONE = "phone"
        const val OFFLINE = "offline"
        const val DETECT = "detect"
        const val RATE = 16_000

        /** Whisper setzt Punkte und Klammer-Geräusche; ein App-Name mit Punkt fände in der Leiste nichts. */
        fun clean(text: String): String {
            val t = text.replace(Regex("""\[[^]]*]|\([^)]*\)|\*[^*]*\*|♪"""), " ").replace(Regex("""\s+"""), " ").trim()
            return if (t.split(' ').size <= 3) t.trimEnd('.', '!', ',') else t
        }
    }
}
