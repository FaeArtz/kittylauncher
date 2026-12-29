package art.faeartz.kittylauncher.owl

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Wo ein Widget liegt: Seite, Zelle, Größe in Zellen, und welches Widget (Katalog-Name). */
/** [full]: füllt seine ganze Seite; Ort und Größe im Raster gelten wieder, wenn man das ausschaltet. */
data class Placement(val instance: String, val widget: String, val page: Int, val col: Int, val row: Int, val w: Int, val h: Int, val full: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("instance", instance).put("widget", widget).put("page", page)
        .put("col", col).put("row", row).put("w", w).put("h", h).apply { if (full) put("full", true) }

    fun overlaps(o: Placement) = page == o.page && (full || o.full || col < o.col + o.w && o.col < col + w && row < o.row + o.h && o.row < row + h)

    companion object {
        fun from(j: JSONObject) = Placement(
            j.getString("instance"), j.getString("widget"), j.getInt("page"),
            j.getInt("col"), j.getInt("row"), j.getInt("w"), j.getInt("h"), j.optBoolean("full"),
        )
    }
}

/**
 * Platzierungen und gespeicherte Widget-Werte (`persist`). `secret`-States liegen verschlüsselt mit einem
 * Schlüssel aus dem Android-Keystore, der das Gerät nie verlässt.
 */
class WidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("owl", Context.MODE_PRIVATE)
    private val lastSaved = HashMap<String, String>()

    var placements: List<Placement>
        get() = runCatching {
            val a = JSONArray(prefs.getString("placements", "[]"))
            (0 until a.length()).map { Placement.from(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        set(v) = prefs.edit().putString("placements", JSONArray(v.map { it.json() }).toString()).apply()

    fun restore(instance: String): JSONObject {
        val out = runCatching { JSONObject(prefs.getString("values:$instance", "{}")!!) }.getOrDefault(JSONObject())
        prefs.getString("secret:$instance", null)?.let { enc ->
            runCatching { JSONObject(decrypt(enc)) }.getOrNull()?.let { s -> s.keys().forEach { k -> out.put(k, s.get(k)) } }
        }
        return out
    }

    fun save(instance: String, plain: JSONObject?, secret: JSONObject?) {
        val p = plain?.toString() ?: "{}"
        val s = secret?.toString() ?: "{}"
        if (lastSaved[instance] == p + "\u0000" + s) return
        lastSaved[instance] = p + "\u0000" + s
        prefs.edit().apply {
            putString("values:$instance", p)
            if (s == "{}") remove("secret:$instance") else putString("secret:$instance", encrypt(s))
        }.apply()
    }

    fun forget(instance: String) {
        prefs.edit().remove("values:$instance").remove("secret:$instance").apply()
        lastSaved.remove(instance)
    }

    /** Werte von Kacheln löschen, die es nicht mehr gibt. */
    fun forgetOthers(placed: Set<String>) = orphans(prefs.all.keys, placed).forEach(::forget)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val bytes = c.iv + c.doFinal(text.toByteArray())
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun decrypt(enc: String): String {
        val bytes = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(c.doFinal(bytes, 12, bytes.size - 12))
    }

    companion object {
        private const val KEY = "kittylauncher-widget-secrets"

        fun orphans(keys: Set<String>, placed: Set<String>): Set<String> =
            keys.filter { it.startsWith("values:") || it.startsWith("secret:") }.map { it.substringAfter(':') }.toSet() - placed
    }
}
