package art.faeartz.kittylauncher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import art.faeartz.kittylauncher.owl.Calm
import art.faeartz.kittylauncher.owl.ShaderGuard
import art.faeartz.kittylauncher.owl.GlPicture
import art.faeartz.kittylauncher.owl.SmallShader
import art.faeartz.kittylauncher.owl.Tilt
import art.faeartz.kittylauncher.owl.untilTick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/** Bewegte Hintergründe in den Farben des Themes, gezeichnet von assets/scenes/<id>.agsl. */
enum class Scene(val id: String, label: String, about: String, val fps: Int, val tilts: Boolean) {
    JELLYFISH("jellyfish", "jellyfish", "glowing pixel jellyfish in dark water", 15, true),
    AURORA("aurora", "northern lights", "slow curtains of light over a black sky", 12, false),
    STARFALL("starfall", "starfall", "a deep black sky, and now and then a shooting star", 15, true),
    FOREST("forest", "night forest", "fir trees, fog, fireflies and the moon", 12, true);
    private val labelEnglish = label
    val label: String get() = tr(labelEnglish)
    private val aboutEnglish = about
    val about: String get() = tr(aboutEnglish)

    companion object {
        /** So viele Pixel ist eine Szene breit (kürzere Seite). */
        const val PIXELS = 200
        fun of(choice: String): Scene? = entries.firstOrNull { it.id == choice }
    }
}

/** Wie lange ein bewegter Hintergrund nach der letzten Berührung noch läuft. */
private const val REST_MS = 60_000L

private fun mayMove(context: Context) = Calm.idle() < REST_MS && context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true

@Composable
internal fun SceneView(scene: Scene, moving: () -> Boolean, onStill: (Bitmap) -> Unit) {
    val context = LocalContext.current
    val theme = Palette.theme
    val guard = remember { ShaderGuard.of(context) }
    val made = remember(scene) {
        runCatching {
            check(!guard.bad("scene:${scene.id}")) { tr("crashed on this phone before") }
            fun read(n: String) = context.assets.open("scenes/$n.agsl").bufferedReader().use { it.readText() }
            val code = read("common") + read(scene.id)
            if (Build.VERSION.SDK_INT >= 33) NewPainter(code) else GlPainter(code)
        }.onFailure { android.util.Log.w("scene", scene.id, it) }.getOrNull()
    } ?: return
    DisposableEffect(made) { onDispose { made.close() } }
    val frame = remember { mutableLongStateOf(0L) }
    // Eigene Uhr: sie steht, solange nichts zu sehen ist, sonst spränge das Bild beim Zurückkommen
    val clock = remember { floatArrayOf(40f) }
    val go by remember { derivedStateOf(moving) }
    val tilt = remember(scene) { if (scene.tilts) Tilt(context.applicationContext, androidx.core.content.ContextCompat.getDisplayOrDefault(context)) else null }
    LaunchedEffect(scene) { guard.trying("scene:${scene.id}"); delay(3000); guard.survived("scene:${scene.id}") }
    LaunchedEffect(scene, go) {
        if (!go) return@LaunchedEffect
        var leaning = false
        try {
            var last = SystemClock.uptimeMillis()
            while (isActive) {
                val move = mayMove(context)
                if (move != leaning) { leaning = move; if (move) tilt?.start() else tilt?.stop() }
                if (!move) { delay(400); last = SystemClock.uptimeMillis(); continue }
                delay(untilTick(Calm.pause(1000L / scene.fps)))
                val now = SystemClock.uptimeMillis()
                clock[0] += (now - last).coerceAtMost(250) / 1000f
                last = now
                if (!made.next(clock[0], tilt?.now())) frame.longValue++
            }
        } finally { tilt?.stop() }
    }
    // Die ersten Bilder kommen auch ohne Bewegung; aus dem fertigen entsteht das weiche für Milchglas und App-Liste
    LaunchedEffect(scene, theme) {
        repeat(6) { delay(60); frame.longValue++ }
        made.copy()?.let(onStill)
    }
    Canvas(Modifier.fillMaxSize()) {
        val tick = frame.longValue
        val u = (minOf(size.width, size.height) / Scene.PIXELS).toInt().coerceAtLeast(1)
        val w = kotlin.math.ceil(size.width / u).toInt()
        val h = kotlin.math.ceil(size.height / u).toInt()
        if (w < 2 || h < 2) return@Canvas
        val values = HashMap<String, FloatArray>()
        fun color(n: String, rgb: Int) { values[n] = floatArrayOf((rgb shr 16 and 255) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f, 1f) }
        color("ink", theme.background); color("lilac", theme.accent); color("deep", theme.accentDeep)
        color("pink", theme.second); color("cyan", theme.third); color("white", theme.foreground)
        values["size"] = floatArrayOf(w.toFloat(), h.toFloat()); values["time"] = floatArrayOf(clock[0])
        values["tilt"] = tilt?.now()?.copyOf() ?: floatArrayOf(0f, 0f)
        drawIntoCanvas { c -> runCatching { made.draw(c.nativeCanvas, w, h, u, values, tick) }.onFailure { android.util.Log.w("scene", "draw", it) } }
    }
}

private interface Painter {
    fun draw(c: android.graphics.Canvas, w: Int, h: Int, u: Int, values: Map<String, FloatArray>, tick: Long)
    /** Bestellt das nächste Bild, ohne vorher neu zu zeichnen; false = das geht hier nur beim Zeichnen. */
    fun next(time: Float, tilt: FloatArray?): Boolean = false
    fun copy(): Bitmap?
    fun close()
}

@RequiresApi(33)
private class NewPainter(code: String) : Painter {
    private val shader = RuntimeShader(code)
    private val paint = Paint()
    private var small: SmallShader? = null
    override fun draw(c: android.graphics.Canvas, w: Int, h: Int, u: Int, values: Map<String, FloatArray>, tick: Long) {
        val s = small?.takeIf { it.width == w && it.height == h } ?: SmallShader.alone(w, h).also { small?.close(); small = it }
        s.nudge.longValue
        val there = s.show(c, w * u.toFloat(), h * u.toFloat())
        if (s.ordered == tick && there) return
        s.ordered = tick
        // Was eine Szene nicht benutzt, kennt der Shader trotzdem: es steht in common.agsl
        values.forEach { (n, v) -> shader.setFloatUniform(n, v) }
        paint.shader = shader
        s.order(paint)
    }
    override fun copy() = small?.copy()
    override fun close() { small?.close(); small = null }
}

/** Vor Android 13. */
private class GlPainter(private val code: String) : Painter {
    private var picture: GlPicture? = null
    private var last: Map<String, FloatArray>? = null
    override fun draw(c: android.graphics.Canvas, w: Int, h: Int, u: Int, values: Map<String, FloatArray>, tick: Long) {
        val p = picture?.takeIf { it.width == w && it.height == h } ?: GlPicture(w, h, code) { android.util.Log.w("scene", it) }.also { picture?.close(); picture = it }
        p.nudge.longValue
        p.show(c, w * u.toFloat(), h * u.toFloat())
        if (p.ordered != tick) { p.ordered = tick; last = values; p.order(values) }
    }
    override fun next(time: Float, tilt: FloatArray?): Boolean {
        val p = picture ?: return false
        val v = HashMap(last ?: return false)
        v["time"] = floatArrayOf(time)
        if (tilt != null) v["tilt"] = tilt.copyOf()
        p.order(v)
        return true
    }
    override fun copy() = picture?.copy()
    override fun close() { picture?.close(); picture = null }
}

/** Eigene Animation (GIF oder WebP) als Hintergrund. */
object OwnMotion {
    const val CHOICE = "motion"
    private const val MAX = 24 shl 20
    /** Zählt neue Dateien; der Name bleibt gleich. */
    var picked by mutableIntStateOf(0); private set

    fun file(c: Context) = File(c.filesDir, "background.anim")

    /** Übernimmt die Datei, wenn sie sich wirklich bewegt (IO). */
    fun take(c: Context, uri: Uri) {
        val data = c.contentResolver.openInputStream(uri).use { s -> art.faeartz.kittylauncher.owl.readCapped(s ?: error(tr("could not open the file")), MAX + 1) }
        check(data.size <= MAX) { tr("bigger than {} MB", MAX shr 20) }
        val tmp = File(c.filesDir, "background-anim.tmp")
        try {
            tmp.writeBytes(data)
            check(load(tmp, IntSize(64, 64)) is AnimatedImageDrawable) { tr("this file does not move") }
            check(tmp.renameTo(file(c))) { tr("could not save it") }
        } finally { tmp.delete() }
        picked++
    }

    /** Verkleinert, bis die kürzere Seite höchstens so groß ist wie auf dem Schirm. */
    fun load(f: File, area: IntSize): Drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { d, info, _ ->
        val s = maxOf(area.width / info.size.width.toFloat(), area.height / info.size.height.toFloat())
        if (s < 1f) d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
    }
}

@Composable
internal fun OwnMotionView(area: IntSize, moving: () -> Boolean, onStill: (Bitmap) -> Unit) {
    val context = LocalContext.current
    val background = Palette.theme.background
    var pic by remember { mutableStateOf<Drawable?>(null) }
    var dark by remember { mutableIntStateOf(0) }
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(area, OwnMotion.picked) {
        if (area.width == 0 || area.height == 0) return@LaunchedEffect
        val got = withContext(Dispatchers.Default) {
            runCatching {
                val d = OwnMotion.load(OwnMotion.file(context), area)
                val first = Bitmap.createBitmap(area.width / 8 + 1, area.height / 8 + 1, Bitmap.Config.ARGB_8888)
                cover(android.graphics.Canvas(first), d, first.width, first.height)
                val px = IntArray(first.width * first.height).also { first.getPixels(it, 0, first.width, 0, 0, first.width, first.height) }
                Triple(d, first, Backdrop.dimBy(px).coerceAtLeast(0.45f))
            }.onFailure { android.util.Log.w("scene", "own", it) }.getOrNull()
        } ?: return@LaunchedEffect
        dark = (got.third * 255).toInt()
        pic = got.first
        android.graphics.Canvas(got.second).drawColor(dark shl 24 or (background and 0xffffff))
        onStill(got.second)
    }
    val go by remember { derivedStateOf(moving) }
    DisposableEffect(pic) {
        val d = pic
        val main = Handler(Looper.getMainLooper())
        d?.callback = object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) { frame.longValue++ }
            override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) { main.postAtTime(what, who, at) }
            override fun unscheduleDrawable(who: Drawable, what: Runnable) = main.removeCallbacks(what, who)
        }
        onDispose { (d as? AnimatedImageDrawable)?.stop(); d?.callback = null; main.removeCallbacksAndMessages(null) }
    }
    LaunchedEffect(pic, go) {
        val d = pic as? AnimatedImageDrawable ?: return@LaunchedEffect
        try {
            while (go && isActive) {
                val move = mayMove(context)
                if (move != d.isRunning) { if (move) d.start() else d.stop() }
                delay(400)
            }
        } finally { d.stop() }
    }
    Canvas(Modifier.fillMaxSize()) {
        frame.longValue
        val d = pic ?: return@Canvas
        drawIntoCanvas { cover(it.nativeCanvas, d, size.width.toInt(), size.height.toInt()); it.nativeCanvas.drawColor(dark shl 24 or (background and 0xffffff)) }
    }
}

/** Mittig, die ganze Fläche gefüllt. Über die Leinwand vergrößert: Android 10 beachtet bei Animationen setBounds nicht. */
private fun cover(c: android.graphics.Canvas, d: Drawable, w: Int, h: Int) {
    val s = maxOf(w / d.intrinsicWidth.toFloat(), h / d.intrinsicHeight.toFloat())
    d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight)
    c.save()
    c.translate((w - d.intrinsicWidth * s) / 2, (h - d.intrinsicHeight * s) / 2)
    c.scale(s, s)
    d.draw(c)
    c.restore()
}
