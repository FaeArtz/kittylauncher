package art.faeartz.kittylauncher.pet

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.ui.Theme
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/** Die Tiere hinter den Kacheln. Sie gehören der App, damit Blättern und Drehen sie nicht aus dem Tritt bringt. */
class Pets(private val app: KittyApp) {
    private val hosts = HashMap<String, PetHost>()

    fun host(instance: String) = hosts.getOrPut(instance) { PetHost(app, instance) }
    fun end(instance: String) { hosts.remove(instance)?.close() }

    companion object {
        const val WIDGET = "native:pet"
        const val OLD_WIDGET = "asset:pet.owl"
    }
}

/**
 * Ein Tier: reicht Lage und Berührungen an den Rust-Kern (kitty-pet) und hält dessen Bild. Gezeichnet wird dort in
 * einem kleinen Raster, hier nur vergrößert. Alles auf dem Hauptthread.
 */
class PetHost(private val app: KittyApp, private val instance: String) {
    private var handle = if (Native.loaded) Native.petNew(app.widgets.store.restore(instance).toString(), System.nanoTime()) else 0L
    private var pixels = IntArray(0)
    var bitmap: Bitmap? = null; private set
    /** Zählt neue Bilder. */
    var frames by mutableIntStateOf(0); private set
    /** Zählt gespeicherte Änderungen, für das Menü. */
    var changes by mutableIntStateOf(0); private set
    private val audio = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)

    val memory: JSONObject get() = if (handle == 0L) JSONObject() else JSONObject(Native.petMemory(handle))
    fun describe(): String = if (handle == 0L) "" else Native.petDescribe(handle)

    fun size(w: Int, h: Int) {
        if (handle == 0L || bitmap?.let { it.width == w && it.height == h } == true) return
        Native.petSize(handle, w, h)
        pixels = IntArray(w * h)
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        step(0f)
    }

    fun theme(t: Theme) {
        if (handle != 0L) Native.petTheme(handle, intArrayOf(t.background, t.surface, t.accent, t.accentDeep, t.second, t.third, t.foreground))
    }

    /** Uhrzeit, Akku und Musik; braucht keine Berechtigung. [back]: die Seite ist gerade wieder zu sehen. */
    fun look(back: Boolean) {
        if (handle == 0L) return
        val b = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val bits = (if (audio.isMusicActive) 1 else 0) or (if ((b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0) 2 else 0) or
            (if (power.isPowerSaveMode) 4 else 0) or (if (back) 8 else 0)
        val t = LocalTime.now()
        Native.petEnv(handle, System.currentTimeMillis(), LocalDate.now().toEpochDay(), t.hour + t.minute / 60f, if (level < 0) 1f else level.toFloat() / scale, bits)
    }

    /** Ein Schritt; gibt Merker und Pause zurück, siehe [Native.petFrame]. */
    fun step(seconds: Float): Int {
        val b = bitmap ?: return 1000 shl 8
        val r = Native.petFrame(handle, seconds, pixels)
        if (r and 1 != 0) { b.setPixels(pixels, 0, b.width, 0, 0, b.width, b.height); frames++ }
        if (r and 2 != 0) save()
        return r
    }

    fun touch(kind: Int, x: Float, y: Float) = handle != 0L && Native.petTouch(handle, kind, x, y)

    fun command(what: String) { if (handle != 0L) { Native.petDo(handle, what); save() } }

    private fun save() {
        app.widgets.store.save(instance, memory, null)
        changes++
    }

    fun close() {
        if (handle != 0L) Native.petClose(handle)
        handle = 0
        bitmap = null
    }
}
