package art.faeartz.kittylauncher.owl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.mutableLongStateOf

/**
 * Rechnet einen Shader in ein kleines Bild und vergrößert es ohne Weichzeichnen (`pixels:` am Shader). Pixelkunst hat
 * auf dem Handy 3×3 Bildschirmpunkte je Pixel; ohne das hier rechnet die Grafikkarte jeden davon neun Mal.
 *
 * Alle Widgets teilen sich ein Blatt ([ShaderSheet]): ein Auftrag je Bild statt einer je Widget, denn jeder Auftrag
 * kostet den Prozessor mehr als das Rechnen selbst. Nur auf dem Hauptthread benutzen.
 */
@RequiresApi(33)
internal class SmallShader private constructor(val width: Int, val height: Int, private val sheet: ShaderSheet, val place: Rect) {
    val node = RenderNode("small shader").also { it.setPosition(place) }
    /** Ab diesem Zeitpunkt fertig gewordene Blätter enthalten dieses Bild. */
    var since = Long.MAX_VALUE
    /** Fürs Neuzeichnen, bevor das zuletzt gezeigte Blatt wieder beschrieben wird. */
    val nudge = mutableLongStateOf(0L)
    var drew: Image? = null
    /** Für welches Bild des Widgets zuletzt bestellt wurde. */
    var ordered = Long.MIN_VALUE
    private val to = RectF()

    /** Zeichnet das letzte fertige Bild; false, solange es noch keins gibt. */
    fun show(c: Canvas, w: Float, h: Float): Boolean {
        val b = sheet.latest(this) ?: return false
        to.set(0f, 0f, w, h)
        c.drawBitmap(b, place, to, SHARP)
        return true
    }

    /** Bestellt das nächste Bild. */
    fun order(paint: Paint) {
        val c = node.beginRecording()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        node.endRecording()
        sheet.ask()
    }

    /** Das letzte fertige Bild zum Weiterverarbeiten. */
    fun copy(): Bitmap? = runCatching { sheet.latest(this)?.copy(Bitmap.Config.ARGB_8888, false)?.let { Bitmap.createBitmap(it, place.left, place.top, width, height) } }.getOrNull()

    fun close() = sheet.remove(this)

    companion object {
        private val SHARP by lazy { Paint().apply { isFilterBitmap = false; isAntiAlias = false } }
        private var shared: ShaderSheet? = null

        /** null, wenn auf dem Blatt kein Platz mehr ist: dann eben direkt zeichnen. */
        fun make(width: Int, height: Int): SmallShader? {
            val sheet = shared ?: ShaderSheet { shared = null }.also { shared = it }
            val at = freeSpot(sheet.places(), width, height, ShaderSheet.WIDTH, ShaderSheet.HEIGHT) ?: return null
            return SmallShader(width, height, sheet, Rect(at.first, at.second, at.first + width, at.second + height)).also(sheet::add)
        }

        /** Auf einem eigenen Blatt, für etwas so Großes wie den Hintergrund. */
        fun alone(width: Int, height: Int): SmallShader =
            SmallShader(width, height, ShaderSheet(width, height, linger = 0) {}, Rect(0, 0, width, height)).also { it.sheet.add(it) }


        /** Erste freie Stelle, oben links zuerst; ein Pixel Abstand. Rechtecke als links, oben, rechts, unten. */
        fun freeSpot(taken: List<IntArray>, w: Int, h: Int, width: Int, height: Int): Pair<Int, Int>? {
            val xs = (taken.map { it[2] + 1 } + 0).distinct().sorted()
            val ys = (taken.map { it[3] + 1 } + 0).distinct().sorted()
            for (y in ys) for (x in xs) {
                if (x + w > width || y + h > height) continue
                if (taken.none { x < it[2] + 1 && it[0] < x + w + 1 && y < it[3] + 1 && it[1] < y + h + 1 }) return x to y
            }
            return null
        }
    }
}

/**
 * Gezeigt wird, was beim Bild davor bestellt wurde: so wartet niemand auf die Grafikkarte. Bei 30 Bildern je Sekunde
 * sieht man die 33 ms nicht.
 */
@RequiresApi(33)
internal class ShaderSheet(private val width: Int = WIDTH, private val height: Int = HEIGHT, private val linger: Long = 3000, private val onClosed: () -> Unit) {
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, KEPT + 3, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
    private val root = RenderNode("shader sheet").also { it.setPosition(0, 0, width, height) }
    private val renderer = HardwareRenderer().apply { setSurface(reader.surface); setContentRoot(root); isOpaque = false }
    private val main = Handler(Looper.getMainLooper())
    private val spots = ArrayList<SmallShader>()
    /** Neueste zuletzt. Ein langsames Widget zeigt noch ein altes Blatt, darum bleiben ein paar liegen. */
    private val kept = ArrayDeque<Image>()
    private var bitmap: Bitmap? = null
    private var stamp = 0L
    private var asked = false
    private var due = false
    private var changed = true
    private val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
    private val flush = Runnable { render() }
    private val end = Runnable { close() }

    fun places(): List<IntArray> = spots.map { it.place.run { intArrayOf(left, top, right, bottom) } }

    fun add(s: SmallShader) { main.removeCallbacks(end); spots += s; changed = true }

    fun remove(s: SmallShader) {
        if (!spots.remove(s)) return
        changed = true
        s.drew = null
        // Beim Blättern kommt gleich das nächste Widget
        if (spots.isEmpty()) main.postDelayed(end, linger)
    }

    /** Alle Widgets eines Bildes bestellen erst, dann wird einmal gerechnet. */
    fun ask() {
        if (asked) return
        asked = true
        main.postAtFrontOfQueue(flush)
    }

    private fun render() {
        asked = false
        if (spots.isEmpty()) return
        if (changed) {
            val c = root.beginRecording()
            c.drawColor(Color.TRANSPARENT, android.graphics.BlendMode.CLEAR)
            spots.forEach { if (it.node.hasDisplayList()) c.drawRenderNode(it.node) }
            root.endRecording()
            changed = spots.any { !it.node.hasDisplayList() }
        }
        renderer.createRenderRequest().syncAndDraw()
        due = true
        val now = System.nanoTime()
        spots.forEach { if (it.since == Long.MAX_VALUE && it.node.hasDisplayList()) it.since = now }
    }

    fun latest(s: SmallShader): Bitmap? {
        if (due) reader.acquireLatestImage()?.let(::take)
        val b = bitmap ?: return null
        if (stamp < s.since) return null
        s.drew = kept.last()
        return b
    }

    private fun take(new: Image) {
        due = false
        val fresh = new.hardwareBuffer?.let { b -> new.fence.use { it.awaitForever() }; Bitmap.wrapHardwareBuffer(b, srgb).also { b.close() } }
        if (fresh == null) { new.close(); return }
        bitmap = fresh
        stamp = new.timestamp
        kept.addLast(new)
        if (kept.size > KEPT) kept.removeFirst().close()
        // Wer noch das älteste zeigt, zeichnet beim nächsten Bild neu; erst danach wird es wieder beschrieben
        if (kept.size == KEPT) spots.forEach { if (it.drew === kept.first()) it.nudge.longValue++ }
    }

    private fun close() {
        if (spots.isNotEmpty()) return
        main.removeCallbacks(flush)
        renderer.destroy()
        root.discardDisplayList()
        bitmap = null
        kept.forEach { it.close() }
        kept.clear()
        reader.close()
        onClosed()
    }

    companion object { const val WIDTH = 800; const val HEIGHT = 512; private const val KEPT = 4 }
}

/** Bildschirmpunkte je Pixel, damit die Höhe etwa [rows] Pixel hat; 1 = kleiner rechnen lohnt nicht. */
internal fun pixelScale(height: Float, rows: Float): Int = if (rows <= 0) 1 else (height / rows + 0.5f).toInt().coerceIn(1, 16)
