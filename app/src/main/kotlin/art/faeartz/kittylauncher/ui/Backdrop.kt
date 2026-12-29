package art.faeartz.kittylauncher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Random
import kotlin.math.sin

/** Was hinter der Startseite liegt: nichts, das Bild zum [Look] oder ein eigenes. */
object Backdrop {
    const val LOOK = "look"
    const val NONE = "none"
    const val PICTURE = "picture"

    private class Images(val sharp: ImageBitmap, val soft: ImageBitmap, val pixels: Boolean)

    private var images by mutableStateOf<Images?>(null)
    private var area by mutableStateOf(IntSize.Zero)
    /** Hinter der Startseite liegt ein Bild: schwache Schrift braucht dann mehr Kontrast. */
    val shown get() = images != null
    /** Zählt neue eigene Bilder; die Datei heißt immer gleich. */
    private var picked by mutableIntStateOf(0)

    fun file(c: Context) = File(c.filesDir, "background.jpg")

    /** Eigenes Bild übernehmen, verkleinert: Kamerabilder wären sonst dutzende MB im Speicher (IO). */
    fun take(c: Context, uri: Uri) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o) }
        check(o.outWidth > 0) { tr("not a picture") }
        val load = BitmapFactory.Options().apply { inSampleSize = sample(o.outWidth, o.outHeight) }
        val bmp = c.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, load) } ?: error(tr("not a picture"))
        val tmp = File(c.filesDir, "background.tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        check(tmp.renameTo(file(c))) { tr("could not save it") }
        picked++
    }

    /** Teiler für BitmapFactory: die kürzere Seite bleibt mindestens 1080 px. */
    fun sample(w: Int, h: Int): Int { var s = 1; while (minOf(w, h) / (s * 2) >= 1080) s *= 2; return s }

    @Composable
    fun View(context: Context, choice: String, moving: () -> Boolean) {
        val scene = Scene.of(choice)
        val live = scene != null || choice == OwnMotion.CHOICE
        val look = Style.look
        val theme = Palette.theme
        LaunchedEffect(choice, look, theme, area, picked) {
            // Bewegte Hintergründe melden ihr Standbild selbst, siehe [still]
            if (live) { images = null; return@LaunchedEffect }
            if (area.width == 0 || area.height == 0) return@LaunchedEffect
            images = withContext(Dispatchers.Default) {
                runCatching {
                    when {
                        choice == PICTURE -> BitmapFactory.decodeFile(file(context).path)?.let { dim(crop(it, area), theme.background) }
                        choice == NONE -> null
                        look == Look.NIGHT -> night(theme, area.width / 2, area.height / 2)
                        look == Look.PIXEL -> city(theme, PIXELS, (PIXELS.toLong() * area.height / area.width).toInt())
                        else -> null
                    }?.let { Images(it.asImageBitmap(), soften(it).asImageBitmap(), choice == LOOK && look == Look.PIXEL) }
                }.getOrNull()
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().onSizeChanged { area = it }.drawBehind {
            drawRect(Palette.background)
            if (!live) images?.let { draw(it.sharp, Offset.Zero, if (it.pixels) FilterQuality.None else FilterQuality.Low) }
        }) {
            val scope = rememberCoroutineScope()
            fun still(b: Bitmap) { scope.launch { images = withContext(Dispatchers.Default) { Images(b.asImageBitmap(), soften(b).asImageBitmap(), scene != null) } } }
            if (scene != null) SceneView(scene, moving, ::still)
            else if (choice == OwnMotion.CHOICE) OwnMotionView(area, moving, ::still)
        }
    }

    /** Weich und dunkel über dem Hintergrund, solange App-Liste oder Treffer davor stehen. */
    @Composable
    fun Veil(amount: () -> Float) {
        if (images == null) return
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().graphicsLayer { alpha = amount().coerceIn(0f, 1f) }.drawBehind {
            drawSoft(this, Offset.Zero)
            drawRect(Palette.background, alpha = 0.6f)
        })
    }

    /** Das weiche Bild so, wie es hinter etwas bei [at] liegt. */
    fun drawSoft(scope: DrawScope, at: Offset) { images?.let { scope.draw(it.soft, at, FilterQuality.Low) } }

    private fun DrawScope.draw(b: ImageBitmap, at: Offset, q: FilterQuality) =
        drawImage(b, dstOffset = IntOffset(-at.x.toInt(), -at.y.toInt()), dstSize = area, filterQuality = q)

    /** Mittig auf das Seitenverhältnis zuschneiden. */
    private fun crop(b: Bitmap, to: IntSize): Bitmap {
        val w = minOf(b.width, (b.height.toLong() * to.width / to.height).toInt()).coerceAtLeast(1)
        val h = minOf(b.height, (b.width.toLong() * to.height / to.width).toInt()).coerceAtLeast(1)
        return Bitmap.createBitmap(b, (b.width - w) / 2, (b.height - h) / 2, w, h)
    }

    /** Eigene Bilder können hell sein, die Schrift darauf ist es immer: helle stärker abdunkeln als dunkle. */
    private fun dim(b: Bitmap, to: Int): Bitmap {
        val small = Bitmap.createScaledBitmap(b, 24, 24, true)
        val px = IntArray(24 * 24).also { small.getPixels(it, 0, 24, 0, 0, 24, 24) }
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawColor((dimBy(px) * 255).toInt() shl 24 or (to and 0xffffff))
        return out
    }

    /** Anteil der Abdunklung: danach ist das Bild im Mittel höchstens zu einem Fünftel hell, mindestens aber 0,25. */
    fun dimBy(px: IntArray): Float {
        val light = px.sumOf { (it shr 16 and 255) * 0.2126 + (it shr 8 and 255) * 0.7152 + (it and 255) * 0.0722 } / px.size / 255
        return (1 - 0.2 / light.coerceAtLeast(0.01)).coerceIn(0.25, 0.85).toFloat()
    }

    /** Stark verkleinert und einmal verwischt; beim Vergrößern glättet die Grafikkarte. */
    private fun soften(b: Bitmap): Bitmap {
        val w = 36
        val h = (w.toLong() * b.height / b.width).toInt().coerceAtLeast(1)
        // In Schritten halbieren, sonst zählen beim Verkleinern nur einzelne Pixel und Sterne flackern durch
        var s = b
        while (s.width / 2 > w) s = Bitmap.createScaledBitmap(s, s.width / 2, (s.height / 2).coerceAtLeast(1), true)
        s = Bitmap.createScaledBitmap(s, w, h, true)
        val src = IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }
        return Bitmap.createBitmap(blur(src, w, h), w, h, Bitmap.Config.ARGB_8888)
    }

    /** 3×3-Mittel, am Rand nur über vorhandene Nachbarn. */
    fun blur(src: IntArray, w: Int, h: Int) = IntArray(w * h) { i ->
        var r = 0; var g = 0; var b = 0; var n = 0
        for (y in (i / w - 1).coerceAtLeast(0)..(i / w + 1).coerceAtMost(h - 1)) for (x in (i % w - 1).coerceAtLeast(0)..(i % w + 1).coerceAtMost(w - 1)) {
            val c = src[y * w + x]; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255; n++
        }
        Palette.OPAQUE or (r / n shl 16) or (g / n shl 8) or (b / n)
    }

    fun mix(a: Int, b: Int, t: Float): Int {
        fun f(s: Int) = ((a shr s and 255) * (1 - t) + (b shr s and 255) * t + 0.5f).toInt().coerceIn(0, 255) shl s
        return Palette.OPAQUE or f(16) or f(8) or f(0)
    }

    private fun night(t: Theme, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val deep = mix(t.background, t.accentDeep, 0.28f)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(mix(t.background, 0, 0.2f), mix(t.background, t.accentDeep, 0.08f), deep, mix(deep, t.second, 0.32f), mix(t.accentDeep, t.second, 0.6f)),
            floatArrayOf(0f, 0.4f, 0.66f, 0.8f, 0.94f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        val rnd = Random(7)
        repeat(170) {
            p.color = mix(t.foreground, if (rnd.nextInt(5) == 0) t.second else 0xffffff, 0.5f)
            val y = rnd.nextFloat() * 0.62f
            p.alpha = ((60 + rnd.nextInt(190)) * (1f - y)).toInt()
            c.drawCircle(rnd.nextFloat() * w, y * h, w * (if (rnd.nextInt(12) == 0) 0.0032f else 0.0017f), p)
        }
        val (mx, my, mr) = Triple(w * 0.86f, h * 0.085f, w * 0.036f)
        p.alpha = 255
        p.shader = RadialGradient(mx, my, mr * 5, mix(t.accent, 0xffffff, 0.6f) and 0xffffff or (0x70 shl 24), 0, Shader.TileMode.CLAMP)
        c.drawCircle(mx, my, mr * 5, p)
        p.shader = null
        p.color = mix(t.foreground, 0xffffff, 0.7f)
        c.drawCircle(mx, my, mr, p)
        fun hill(y: Float, swing: Float, wave: Float, color: Int) {
            p.color = color
            val path = Path().apply {
                moveTo(0f, h.toFloat())
                for (x in 0..w step 2) { val a = x.toFloat() / w * wave; lineTo(x.toFloat(), h * (y + swing * (sin(a) + 0.4f * sin(a * 2.3f)))) }
                lineTo(w.toFloat(), h.toFloat()); close()
            }
            c.drawPath(path, p)
        }
        hill(0.80f, 0.028f, 5.5f, mix(t.background, t.accentDeep, 0.42f))
        hill(0.87f, 0.022f, 7.4f, mix(t.background, t.accentDeep, 0.2f))
        hill(0.935f, 0.012f, 4.8f, mix(t.background, t.accentDeep, 0.06f))
        return out
    }

    /** Breite des Pixelbilds; hochskaliert ergibt das deutlich sichtbare Kästchen. */
    private const val PIXELS = 64
    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    fun city(t: Theme, w: Int, h: Int): Bitmap = Bitmap.createBitmap(cityPixels(t, w, h), w, h, Bitmap.Config.ARGB_8888)

    fun cityPixels(t: Theme, w: Int, h: Int): IntArray {
        val px = IntArray(w * h) { mix(t.background, 0, 0f) }
        val horizon = (h * 0.25f).toInt()
        val sky = listOf(0f, 0.1f, 0.2f, 0.34f, 0.52f).map { mix(t.background, t.accentDeep, it) } + mix(t.accentDeep, t.second, 0.35f) + mix(t.accentDeep, t.second, 0.7f)
        for (y in 0 until horizon) for (x in 0 until w) {
            val f = y.toFloat() / horizon * (sky.size - 1)
            px[y * w + x] = sky[(f.toInt() + if ((f % 1f) * 16 > BAYER[y % 4 * 4 + x % 4]) 1 else 0).coerceAtMost(sky.size - 1)]
        }
        val rnd = Random(11)
        repeat(26) { px[rnd.nextInt((horizon * 0.7f).toInt().coerceAtLeast(1)) * w + rnd.nextInt(w)] = mix(if (rnd.nextInt(4) == 0) t.second else t.foreground, 0, 0f) }
        // Sichel: ein Kreis, aus dem ein zweiter herausgeschnitten ist
        val (mx, my) = w * 9 / 16 to h * 7 / 100
        for (y in -4..4) for (x in -4..4) if (x * x + y * y < 18 && (x - 2) * (x - 2) + (y + 1) * (y + 1) > 10) {
            val at = (my + y) * w + mx + x
            if (my + y in 0 until h && mx + x in 0 until w) px[at] = mix(t.foreground, 0xffffff, 0.7f)
        }
        val house = mix(t.background, t.accentDeep, 0.09f)
        var x = 0
        while (x < w) {
            val wide = 4 + rnd.nextInt(5)
            val top = (horizon - 4 - rnd.nextInt((h * 0.06f).toInt().coerceAtLeast(1))).coerceAtLeast(0)
            for (hx in x until minOf(x + wide, w)) for (y in top until horizon) {
                val window = hx > x && hx < x + wide - 1 && (hx - x) % 2 == 1 && (y - top) % 3 == 2
                px[y * w + hx] = if (window && rnd.nextInt(5) < 2) mix(if (rnd.nextBoolean()) t.second else t.accent, t.background, 0.2f) else house
            }
            x += wide + rnd.nextInt(2)
        }
        // Darunter läuft der Boden ins Schwarze aus, dort stehen die Kacheln
        for (y in horizon until minOf(horizon + 8, h)) for (gx in 0 until w)
            px[y * w + gx] = if ((y - horizon) * 2 > BAYER[y % 4 * 4 + gx % 4]) mix(t.background, 0, 0f) else house
        return px
    }
}
