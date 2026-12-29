package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.app.ApplicationExitInfo
import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Manche Grafiktreiber stürzen über einen Shader und reißen den Launcher mit, bei jedem Start wieder. Darum steht
 * er beim ersten Zeichnen als "versucht" da; war das zweimal das Letzte, bleibt er bis zum nächsten Systemupdate aus.
 * Hat der Mensch oder ein Update den Launcher gleich nach dem Start beendet, war es nicht der Shader.
 */
class ShaderGuard(context: Context) {
    private val sp = context.getSharedPreferences("shaders", Context.MODE_PRIVATE)
    private val seen = HashSet<String>()

    init {
        // Auch nach einem Update des Launchers neu versuchen: vorher konnte ein Shader zu Unrecht hier landen
        val system = Build.FINGERPRINT + "/" + art.faeartz.kittylauncher.BuildConfig.VERSION_CODE
        if (sp.getString("system", null) != system) sp.edit().clear().putString("system", system).commit()
        val tried = sp.all.filterKeys { it.startsWith("trying:") }
        val end = if (tried.isEmpty() || Build.VERSION.SDK_INT < 30) null else runCatching {
            context.getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 8)
                .firstOrNull { it.processName == context.packageName }?.let { it.reason to it.timestamp }
        }.getOrNull()
        sp.edit().apply {
            for ((key, at) in tried) {
                remove(key)
                val id = key.removePrefix("trying:")
                if (!harmless(end?.first, (end?.second ?: 0) - (at as? Long ?: 0))) putInt("died:$id", sp.getInt("died:$id", 0) + 1)
            }
        }.commit()
    }

    fun bad(id: String) = sp.getInt("died:$id", 0) >= 2
    /** commit statt apply: es muss auf der Platte sein, bevor der Treiber drankommt. */
    fun trying(id: String) { if (seen.add(id)) sp.edit().putLong("trying:$id", System.currentTimeMillis()).commit() }
    fun survived(id: String) { sp.edit().remove("trying:$id").remove("died:$id").apply() }

    companion object {
        /**
         * Ob der Prozess ohne Zutun des Shaders endete. Hing der Launcher schon [lived] ms und wurde dann von Hand
         * beendet, zählt es weiter: 3 s nach dem ersten Bild wäre der Shader sonst freigesprochen.
         */
        fun harmless(reason: Int?, lived: Long): Boolean = when (reason) {
            null, ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_UNKNOWN -> false
            else -> lived in 0..4000
        }

        private var one: ShaderGuard? = null

        /**
         * Der Launcher ist nicht mehr zu sehen und läuft noch: was bis hierher gezeichnet hat, hat ihn nicht abstürzen
         * lassen. Vor Android 11 verrät Android nicht, warum ein Prozess endete, da zählte sonst jedes Beenden.
         */
        fun left() { one?.run { val e = sp.edit(); sp.all.keys.filter { it.startsWith("trying:") }.forEach { e.remove(it) }; e.apply() } }
        fun of(c: Context) = one ?: ShaderGuard(c.applicationContext).also { one = it }
    }
}

/** Wiederholendes Bild, dessen Koordinaten 0 bis 1 laufen: für `name.eval(uv)` und Texturen auf 3D-Formen. */
internal fun ImageBitmap.unitShader(): BitmapShader = BitmapShader(asAndroidBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    .apply { setLocalMatrix(Matrix().apply { setScale(1f / width, 1f / height) }) }

@Composable
fun OwlShader(n: OwlNode, ctx: OwlContext, modifier: Modifier) {
    val fallback = n.color("fallback") ?: Palette.surface
    if (Build.VERSION.SDK_INT < 33) { OlderShader(n, ctx, modifier, fallback); return }
    val code = n.props.optString("code")
    val guard = ShaderGuard.of(LocalContext.current)
    val id = remember(code) { StoreCatalog.sha256(code.toByteArray()).take(16) }
    val made = remember(code) {
        if (guard.bad(id)) Result.failure(Exception(tr("this shader crashed the launcher on this phone, so it stays off")))
        else runCatching { RuntimeShader("uniform float2 size;\nuniform float time;\n$code") }
    }
    LaunchedEffect(made) { made.exceptionOrNull()?.let { ctx.problem("shader: ${it.message?.lineSequence()?.firstOrNull { l -> l.isNotBlank() }}") } }
    val shader = made.getOrNull()
    if (shader == null) { Box(modifier.background(fallback)); return }
    val paint = remember { Paint() }
    LaunchedEffect(id) { delay(3000); guard.survived(id) }
    // Ohne `time` kommt vielleicht nie ein zweites Bild, das erste muss also schon stimmen
    val rows = if (TIME.containsMatchIn(code)) (OwlValues.num(n.props.opt("pixels")) ?: 0.0).toFloat() else 0f
    val small = remember(id) { arrayOfNulls<SmallShader>(1) }
    DisposableEffect(id) { onDispose { small[0]?.close(); small[0] = null } }
    val wantsTilt = TILT.containsMatchIn(code) && n.bool("tilt")
    val context = LocalContext.current
    val tilt = remember(wantsTilt) { if (wantsTilt) Tilt(context.applicationContext, androidx.core.content.ContextCompat.getDisplayOrDefault(context)) else null }
    val seen = ctx.visible.value
    DisposableEffect(tilt, seen) {
        if (seen) tilt?.start()
        onDispose { tilt?.stop() }
    }
    Canvas(modifier) {
        if (size.width < 1 || size.height < 1) return@Canvas
        // liest frame: ein Shader mit time zeichnet mit jedem Bild neu
        val tick = ctx.frame.value
        val problem = uniforms(shader, n.props.optJSONObject("uniforms"), ctx.images)
        if (problem != null) {
            if (problem.isNotEmpty()) ctx.problem("shader: $problem")
            drawRect(fallback)
            return@Canvas
        }
        if (tilt != null) runCatching { shader.setFloatUniform("tilt", tilt.now()) }
        else if (TILT.containsMatchIn(code)) runCatching { shader.setFloatUniform("tilt", 0f, 0f) }
        guard.trying(id)
        paint.shader = shader
        drawIntoCanvas {
            val c = it.nativeCanvas
            fun draws(w: Float, h: Float) = runCatching { shader.setFloatUniform("size", w, h); shader.setFloatUniform("time", ctx.seconds()) }
            val u = pixelScale(size.height, rows)
            val done = u > 1 && c.isHardwareAccelerated && runCatching {
                val w = kotlin.math.ceil(size.width / u).toInt()
                val h = kotlin.math.ceil(size.height / u).toInt()
                val s = small[0]?.takeIf { o -> o.width == w && o.height == h } ?: SmallShader.make(w, h).also { o -> small[0]?.close(); small[0] = o } ?: return@runCatching false
                s.nudge.longValue
                val there = s.show(c, w * u.toFloat(), h * u.toFloat())
                // Nur neu gezeigt, weil das alte Blatt weg muss: dafür nichts Neues rechnen
                if (s.ordered != tick || !there) {
                    s.ordered = tick
                    draws(w.toFloat(), h.toFloat())
                    s.order(paint)
                }
                there
            }.getOrDefault(false)
            if (!done) { draws(size.width, size.height); c.drawRect(0f, 0f, size.width, size.height, paint) }
        }
    }
}

/** Vor Android 13: über OpenGL, siehe [GlPicture]. */
@Composable
private fun OlderShader(n: OwlNode, ctx: OwlContext, modifier: Modifier, fallback: androidx.compose.ui.graphics.Color) {
    val code = n.props.optString("code")
    val context = LocalContext.current
    val guard = ShaderGuard.of(context)
    val id = remember(code) { StoreCatalog.sha256(code.toByteArray()).take(16) }
    val full = remember(code) { "uniform float2 size;\nuniform float time;\n$code" }
    val problem = remember(code) {
        if (guard.bad(id)) tr("this shader crashed the launcher on this phone, so it stays off")
        else runCatching { GlslText.of(full) }.exceptionOrNull()?.message
    }
    LaunchedEffect(problem) { problem?.let { ctx.problem("shader: $it") } }
    if (problem != null) { Box(modifier.background(fallback)); return }
    LaunchedEffect(id) { delay(3000); guard.survived(id) }
    val rows = (OwlValues.num(n.props.opt("pixels")) ?: 0.0).toFloat()
    val slot = remember(id) { arrayOfNulls<GlPicture>(1) }
    DisposableEffect(id) { onDispose { slot[0]?.close(); slot[0] = null } }
    val wantsTilt = TILT.containsMatchIn(code) && n.bool("tilt")
    val tilt = remember(wantsTilt) { if (wantsTilt) Tilt(context.applicationContext, androidx.core.content.ContextCompat.getDisplayOrDefault(context)) else null }
    val seen = ctx.visible.value
    DisposableEffect(tilt, seen) {
        if (seen) tilt?.start()
        onDispose { tilt?.stop() }
    }
    Canvas(modifier) {
        if (size.width < 1 || size.height < 1) return@Canvas
        val tick = if (TIME.containsMatchIn(code)) ctx.frame.value else 0L
        val u = if (rows > 0) pixelScale(size.height, rows) else pixelScaleFor(size.width, size.height)
        val w = kotlin.math.ceil(size.width / u).toInt()
        val h = kotlin.math.ceil(size.height / u).toInt()
        val g = slot[0]?.takeIf { it.width == w && it.height == h }
            ?: GlPicture(w, h, full) { ctx.problem("shader: $it") }.also { slot[0]?.close(); slot[0] = it }
        g.nudge.longValue
        val values = floats(n.props.optJSONObject("uniforms"))
        // Gezeichnet wird auch, weil ein Bild fertig ist: dann nur zeigen, sonst liefe es ohne Pause
        val key = tick * 31 + values.values.fold(7) { a, b -> a * 31 + b.contentHashCode() }
        if (g.ordered != key) {
            g.ordered = key
            guard.trying(id)
            values["size"] = floatArrayOf(w.toFloat(), h.toFloat())
            values["time"] = floatArrayOf(ctx.seconds().toFloat())
            values["tilt"] = tilt?.now() ?: floatArrayOf(0f, 0f)
            g.order(values)
        }
        var there = false
        drawIntoCanvas { there = g.show(it.nativeCanvas, w * u.toFloat(), h * u.toFloat(), smooth = rows <= 0) }
        if (!there) drawRect(fallback)
    }
}

private fun floats(u: JSONObject?): HashMap<String, FloatArray> {
    val out = HashMap<String, FloatArray>()
    for (name in u?.keys() ?: return out) {
        val v = u.opt(name)
        val c = OwlValues.color(v)
        out[name] = when {
            c != null -> floatArrayOf(c.red, c.green, c.blue, c.alpha)
            v is JSONArray -> ArrayList<Float>().also { flat(v, it) }.toFloatArray()
            else -> floatArrayOf((OwlValues.num(v) ?: 0.0).toFloat())
        }
    }
    return out
}

private val TILT = Regex("""\buniform\s+float2\s+tilt\b""")
private val TIME = Regex("""\btime\b""")

/** null = alles gesetzt, "" = ein Bild lädt noch, sonst was nicht stimmt. */
@RequiresApi(33)
private fun uniforms(s: RuntimeShader, u: JSONObject?, images: OwlImages): String? {
    for (name in u?.keys() ?: return null) {
        val v = u.opt(name)
        val color = OwlValues.color(v)
        try {
            when {
                color != null -> try {
                    s.setFloatUniform(name, floatArrayOf(color.red, color.green, color.blue, color.alpha))
                } catch (_: IllegalArgumentException) {
                    s.setColorUniform(name, android.graphics.Color.argb(color.alpha, color.red, color.green, color.blue))
                }
                v is String -> s.setInputShader(name, (images.get(v) ?: return "").unitShader())
                v is JSONArray -> s.setFloatUniform(name, ArrayList<Float>().also { flat(v, it) }.toFloatArray())
                else -> {
                    val x = OwlValues.num(v) ?: 0.0
                    try { s.setFloatUniform(name, x.toFloat()) } catch (_: IllegalArgumentException) { s.setIntUniform(name, x.toInt()) }
                }
            }
        } catch (e: IllegalArgumentException) {
            return "uniform '$name': ${e.message}"
        }
    }
    return null
}

private fun flat(a: JSONArray, into: ArrayList<Float>) {
    for (i in 0 until a.length()) {
        if (into.size >= 4096) return
        when (val x = a.opt(i)) { is JSONArray -> flat(x, into); else -> into += (OwlValues.num(x) ?: 0.0).toFloat() }
    }
}
