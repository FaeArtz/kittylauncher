package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.Native
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Alle Aufrufe in die Widget-Engine laufen auf diesem einen Thread: die Rust-Seite hält ihre Widgets
 * thread-lokal (siehe native/crates/kitty-core/src/owl.rs), ein anderer Thread fände sie nicht.
 */
object Owl {
    val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "owl").apply { isDaemon = true } }.asCoroutineDispatcher()

    suspend fun call(op: String, id: Long = 0, arg: JSONObject? = null): JSONObject = withContext(thread) {
        val out = if (Native.loaded) Native.owl(op, id, arg?.toString() ?: "") else """{"error":"kitty-core nicht geladen"}"""
        JSONObject(out)
    }
}
