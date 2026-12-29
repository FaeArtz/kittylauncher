package art.faeartz.kittylauncher.owl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.runtime.mutableLongStateOf
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Dasselbe wie [SmallShader] für Handys vor Android 13, die keine AGSL-Shader kennen: der Code wird nach GLSL
 * übersetzt und in ein kleines Bild gerechnet. Nur auf dem Hauptthread benutzen; gerechnet wird auf einem eigenen.
 */
internal class GlPicture(val width: Int, val height: Int, agsl: String, private val onProblem: (String) -> Unit) {
    /** Ein neues Bild ist fertig. */
    val nudge = mutableLongStateOf(0L)
    var ordered = Long.MIN_VALUE
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
    private val program = GlProgram(width, height, GlslText.of(agsl))
    private val to = RectF()
    private var ready = false
    private var busy = false
    private var closed = false
    private var failed = false
    private var waiting: Map<String, FloatArray>? = null

    fun show(c: Canvas, w: Float, h: Float, smooth: Boolean = false): Boolean {
        if (!ready) return false
        to.set(0f, 0f, w, h)
        c.drawBitmap(bitmap, null, to, if (smooth) SMOOTH else SHARP)
        return true
    }

    /** Bestellt das nächste Bild. Rechnet das vorige noch, zählt nur die letzte Bestellung. */
    fun order(uniforms: Map<String, FloatArray>) {
        if (closed || failed) return
        if (busy) { waiting = uniforms; return }
        busy = true
        GlThread.post {
            val r = runCatching { program.draw(uniforms, pixels) }
            MAIN.post { done(r.exceptionOrNull()) }
        }
    }

    private fun done(e: Throwable?) {
        busy = false
        if (closed) return
        if (e != null) { failed = true; onProblem(e.message ?: "does not work on this phone"); return }
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        ready = true
        nudge.longValue++
        waiting?.let { waiting = null; order(it) }
    }

    fun copy(): Bitmap? = if (ready) bitmap.copy(Bitmap.Config.ARGB_8888, false) else null

    fun close() {
        if (closed) return
        closed = true
        waiting = null
        GlThread.post { program.delete() }
    }

    companion object {
        private val MAIN = Handler(Looper.getMainLooper())
        private val SHARP = Paint().apply { isFilterBitmap = false }
        private val SMOOTH = Paint().apply { isFilterBitmap = true }
    }
}

/** AGSL nach GLSL ES 3.00. Bilder als Eingang (`uniform shader`) gehen nicht. */
internal object GlslText {
    private val TYPES = buildMap {
        for ((from, to) in listOf("float" to "vec", "half" to "vec", "int" to "ivec", "short" to "ivec", "bool" to "bvec")) for (n in 2..4) put("$from$n", "$to$n")
        for (from in listOf("float", "half")) for (n in 2..4) put("$from${n}x$n", "mat$n")
        put("half", "float"); put("short", "int")
    }
    private val WORD = Regex("""\b(?:(?:float|half)(?:[234]x[234]|[234])|(?:int|short|bool)[234]|half|short)\b""")
    private val MAIN = Regex("""\bmain\s*\(""")
    private val COLOR = Regex("""\blayout\s*\(\s*color\s*\)""")
    private val INPUT = Regex("""\buniform\s+(?:shader|colorFilter|blender)\b""")

    /** Wirft, wenn der Code etwas benutzt, das es dort nicht gibt. */
    fun of(agsl: String): String {
        require(!INPUT.containsMatchIn(agsl)) { "shaders with pictures need android 13" }
        val body = agsl.replace(COLOR, "").replace(WORD) { TYPES[it.value] ?: it.value }.replace(MAIN, "agsl_main(")
        // Zeile 0 liest glReadPixels zuerst und ist im Bild die oberste: y stimmt so schon
        return "#version 300 es\nprecision highp float;\nprecision highp int;\nout vec4 agsl_out;\n" +
            "#define saturate(x) clamp(x, 0.0, 1.0)\n#line 1\n$body\nvoid main() { agsl_out = vec4(agsl_main(gl_FragCoord.xy)); }\n"
    }
}

/** Ein Thread mit einem Grafikkontext für alle [GlPicture]s. */
private object GlThread {
    private val handler by lazy { Handler(HandlerThread("gl pictures", android.os.Process.THREAD_PRIORITY_DISPLAY).also { it.start() }.looper) }
    private var tried = false
    private var works = false

    fun post(what: () -> Unit) { handler.post(what) }

    /** Nur auf dem eigenen Thread. */
    fun need() {
        if (!tried) { tried = true; works = start() }
        check(works) { "no opengl on this phone" }
    }

    private fun start(): Boolean {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (!EGL14.eglInitialize(d, IntArray(2), 0, IntArray(2), 1)) return false
        val found = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        val want = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
        if (!EGL14.eglChooseConfig(d, want, 0, found, 0, 1, n, 0) || n[0] < 1) return false
        val c = EGL14.eglCreateContext(d, found[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        val s = EGL14.eglCreatePbufferSurface(d, found[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        return c != EGL14.EGL_NO_CONTEXT && s != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(d, s, s, c)
    }
}

/** Alles hier läuft auf dem [GlThread]. */
private class GlProgram(private val width: Int, private val height: Int, private val code: String) {
    private class Slot(val at: Int, val type: Int, val count: Int)
    private var program = 0
    private val frame = IntArray(1)
    private val texture = IntArray(1)
    private val slots = HashMap<String, Slot>()

    fun draw(uniforms: Map<String, FloatArray>, into: ByteBuffer) {
        GlThread.need()
        if (program == 0) build()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame[0])
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(program)
        for ((name, v) in uniforms) slots[name]?.let { set(it, v) }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        into.rewind()
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, into)
        val e = GLES30.glGetError()
        check(e == GLES30.GL_NO_ERROR) { "opengl error $e" }
    }

    private fun set(s: Slot, v: FloatArray) {
        fun some(size: Int) = minOf(s.count, v.size / size)
        when (s.type) {
            GLES30.GL_FLOAT -> GLES30.glUniform1fv(s.at, some(1), v, 0)
            GLES30.GL_FLOAT_VEC2 -> GLES30.glUniform2fv(s.at, some(2), v, 0)
            GLES30.GL_FLOAT_VEC3 -> GLES30.glUniform3fv(s.at, some(3), v, 0)
            GLES30.GL_FLOAT_VEC4 -> GLES30.glUniform4fv(s.at, some(4), v, 0)
            GLES30.GL_FLOAT_MAT2 -> GLES30.glUniformMatrix2fv(s.at, some(4), false, v, 0)
            GLES30.GL_FLOAT_MAT3 -> GLES30.glUniformMatrix3fv(s.at, some(9), false, v, 0)
            GLES30.GL_FLOAT_MAT4 -> GLES30.glUniformMatrix4fv(s.at, some(16), false, v, 0)
            GLES30.GL_INT, GLES30.GL_BOOL -> GLES30.glUniform1iv(s.at, some(1), IntArray(v.size) { v[it].toInt() }, 0)
        }
    }

    private fun build() {
        val p = GLES30.glCreateProgram()
        val parts = listOf(GLES30.GL_VERTEX_SHADER to FULL, GLES30.GL_FRAGMENT_SHADER to code).map { (kind, text) ->
            val s = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(s, text)
            GLES30.glCompileShader(s)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, it, 0) }[0] != 0
            if (!ok) { val why = GLES30.glGetShaderInfoLog(s); GLES30.glDeleteShader(s); GLES30.glDeleteProgram(p); error(why.lineSequence().firstOrNull { it.isNotBlank() } ?: "does not compile") }
            GLES30.glAttachShader(p, s); s
        }
        GLES30.glLinkProgram(p)
        parts.forEach(GLES30::glDeleteShader)
        val linked = IntArray(1).also { GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, it, 0) }[0] != 0
        if (!linked) { GLES30.glDeleteProgram(p); error("does not link") }
        val many = IntArray(1).also { GLES30.glGetProgramiv(p, GLES30.GL_ACTIVE_UNIFORMS, it, 0) }[0]
        val count = IntArray(1); val type = IntArray(1)
        for (i in 0 until many) {
            val name = GLES30.glGetActiveUniform(p, i, count, 0, type, 0)
            slots[name.removeSuffix("[0]")] = Slot(GLES30.glGetUniformLocation(p, name), type[0], count[0])
        }
        GLES30.glGenTextures(1, texture, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture[0])
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
        GLES30.glGenFramebuffers(1, frame, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture[0], 0)
        program = p
        check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "no picture to draw into" }
    }

    fun delete() {
        if (program == 0) return
        GLES30.glDeleteProgram(program); program = 0
        GLES30.glDeleteFramebuffers(1, frame, 0)
        GLES30.glDeleteTextures(1, texture, 0)
    }

    private companion object {
        /** Ein Dreieck, das die ganze Fläche bedeckt. */
        const val FULL = "#version 300 es\nvoid main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }\n"
    }
}

/** Bildschirmpunkte je Pixel, wenn das Widget selbst keine Pixelgröße nennt: höchstens etwa 250 000 Pixel. */
internal fun pixelScaleFor(w: Float, h: Float): Int = kotlin.math.ceil(kotlin.math.sqrt(w * h / 250_000f)).toInt().coerceAtLeast(1)
