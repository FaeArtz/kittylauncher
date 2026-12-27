package art.faeartz.kittylauncher.owl

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Display
import android.view.Surface
import kotlin.math.hypot

/**
 * Wohin unten ist, für Shader mit `tilt: true`. Der Sensor läuft nur, solange so ein Widget zu sehen ist, und die Werte
 * gehen nur ins Bild: das Widget selbst bekommt sie nie zu lesen.
 */
class Tilt(context: Context, private val display: Display?) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val spring = Slosh()
    private var last = 0L

    fun start() {
        val s = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() { sensors?.unregisterListener(this) }

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y) = down(e.values[0], e.values[1], display?.rotation ?: Surface.ROTATION_0)
        spring.aim(x, y)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Für `uniform float2 tilt`: aufrecht ist 0, 0; so stimmt es auch dort, wo niemand es setzt. */
    fun now(nanos: Long = System.nanoTime()): FloatArray {
        val dt = if (last == 0L) 0f else ((nanos - last) / 1e9f)
        last = nanos
        spring.step(dt)
        return floatArrayOf(spring.x, 1f - spring.y)
    }

    companion object {
        /** Schwerkraft auf dem Bildschirm (x nach rechts, y nach unten) aus dem, was der Sensor misst. */
        fun down(ax: Float, ay: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
            Surface.ROTATION_90 -> ay to ax
            Surface.ROTATION_180 -> ax to -ay
            Surface.ROTATION_270 -> -ay to -ax
            else -> -ax to ay
        }
    }
}

/** Eine Feder zieht zur neuen Richtung und schwingt etwas über, wie eine Flüssigkeit. */
class Slosh {
    var x = 0f; private set
    var y = 1f; private set
    private var vx = 0f
    private var vy = 0f
    private var tx = 0f
    private var ty = 1f

    /** Liegt das Handy flach, gibt es auf dem Bildschirm kein Unten: dann langsam zurück nach aufrecht. */
    fun aim(gx: Float, gy: Float) {
        val m = hypot(gx, gy)
        val sure = ((m / G - 0.12f) / 0.25f).coerceIn(0f, 1f)
        val nx = if (m > 0.01f) gx / m * sure else 0f
        val ny = (if (m > 0.01f) gy / m * sure else 0f) + (1 - sure)
        val n = hypot(nx, ny)
        if (n < 0.05f) return
        // Eine ruhige Hand zittert auch
        if (hypot(nx / n - tx, ny / n - ty) < 0.03f) return
        tx = nx / n; ty = ny / n
    }

    fun step(dt: Float) {
        // Nach einer Pause nicht nachholen, was niemand gesehen hat
        if (dt > 0.5f) { x = tx; y = ty; vx = 0f; vy = 0f; return }
        var left = dt
        while (left > 0f) {
            val h = minOf(left, 0.01f)
            vx += ((tx - x) * PULL - vx * DRAG) * h; vy += ((ty - y) * PULL - vy * DRAG) * h
            x += vx * h; y += vy * h
            left -= h
        }
    }

    private companion object { const val G = 9.81f; const val PULL = 24f; const val DRAG = 4.2f }
}
