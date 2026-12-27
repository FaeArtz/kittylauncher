package art.faeartz.kittylauncher.owl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import androidx.annotation.RequiresApi

/**
 * Rechnet einen Shader in ein kleines Bild und vergrößert es ohne Weichzeichnen (`pixels:` am Shader). Pixelkunst hat
 * auf dem Handy 3×3 Bildschirmpunkte je Pixel; ohne das hier rechnet die Grafikkarte jeden davon neun Mal.
 *
 * Gezeigt wird, was beim Bild davor bestellt wurde: so wartet niemand auf die Grafikkarte. Bei 30 Bildern je Sekunde
 * sieht man die 33 ms nicht.
 */
@RequiresApi(33)
internal class SmallShader(val width: Int, val height: Int) {
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
    private val node = RenderNode("small shader").also { it.setPosition(0, 0, width, height) }
    private val renderer = HardwareRenderer().apply { setSurface(reader.surface); setContentRoot(node); isOpaque = false }
    /** Das gezeigte Bild und das davor: an dem kann der Bildschirm noch zeichnen. */
    private var shown: Image? = null
    private var before: Image? = null
    private var bitmap: Bitmap? = null
    private val sharp = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val to = RectF()
    private val srgb = ColorSpace.get(ColorSpace.Named.SRGB)

    /** Zeichnet das letzte fertige Bild; false, solange es noch keins gibt. */
    fun show(c: Canvas, w: Float, h: Float): Boolean {
        reader.acquireLatestImage()?.let { new ->
            val buffer = new.hardwareBuffer
            val fresh = buffer?.let { b -> new.fence.use { it.awaitForever() }; Bitmap.wrapHardwareBuffer(b, srgb).also { b.close() } }
            if (fresh == null) new.close() else {
                before?.close()
                before = shown
                shown = new
                bitmap = fresh
            }
        }
        val b = bitmap ?: return false
        to.set(0f, 0f, w, h)
        c.drawBitmap(b, null, to, sharp)
        return true
    }

    /** Bestellt das nächste Bild. */
    fun order(paint: Paint) {
        val c = node.beginRecording()
        c.drawColor(Color.TRANSPARENT, android.graphics.BlendMode.CLEAR)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        node.endRecording()
        renderer.createRenderRequest().syncAndDraw()
    }

    fun close() {
        renderer.destroy()
        node.discardDisplayList()
        bitmap = null
        shown?.close()
        before?.close()
        reader.close()
    }

    companion object {
        private const val IMAGES = 4

        /** Bildschirmpunkte je Pixel, damit die Höhe etwa [rows] Pixel hat; 1 = kleiner rechnen lohnt nicht. */
        fun scale(height: Float, rows: Float): Int = if (rows <= 0) 1 else (height / rows + 0.5f).toInt().coerceIn(1, 16)
    }
}
