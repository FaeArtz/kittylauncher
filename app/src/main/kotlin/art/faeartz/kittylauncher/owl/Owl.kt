package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.Native
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Alle Aufrufe in die Widget-Engine laufen auf diesem einen Thread: die Rust-Seite hält ihre Widgets
 * thread-lokal (siehe native/crates/kitty-core/src/owl.rs), ein anderer Thread fände sie nicht.
 */
object Owl {
    val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "owl").apply { isDaemon = true } }.asCoroutineDispatcher()

    suspend fun call(op: String, id: Long = 0, arg: JSONObject? = null): JSONObject = withContext(thread) {
        val out = if (Native.loaded) Native.owl(op, id, arg?.toString() ?: "") else """{"error":"kitty-core not loaded"}"""
        JSONObject(out)
    }

    /** Ein Bild eines Canvas; ohne JSON, weil es bis zu 60-mal in der Sekunde vorkommt. */
    suspend fun paint(id: Long, canvas: Int, w: Float, h: Float, time: Double, seen: Long): Result<Drawn> = withContext(thread) {
        val b = (if (Native.loaded) Native.owlPaint(id, canvas, w, h, time, seen) else null) ?: return@withContext Result.failure(IllegalStateException(tr("kitty-core not loaded")))
        val head = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        when (b[0].toInt()) {
            0 -> Result.failure(IllegalStateException(String(b, 10, b.size - 10)))
            else -> Result.success(Drawn(if (b[0].toInt() == 2) Drawing(b, 10) else null, head.getLong(2), b[1].toInt() != 0))
        }
    }
}
