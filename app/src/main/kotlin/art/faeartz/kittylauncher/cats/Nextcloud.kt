package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/** Das Nötigste von Nextcloud: anmelden über den Browser und eine Datei lesen und schreiben. Ohne Android, damit testbar. */
class Nextcloud(val server: String, private val login: String, private val password: String, private val userId: String) {
    class Http(val code: Int, message: String) : Exception(message)
    data class Remote(val text: String, val etag: String)

    private val files get() = "$server/remote.php/dav/files/${enc(userId)}"

    /** Inhalt und ETag, null ohne Datei. */
    fun read(path: String): Remote? = request("GET", "$files/${encPath(path)}") { c ->
        when (c.responseCode) {
            200 -> {
                check(c.contentLengthLong <= MAX) { tr("the file is too big") }
                val text = c.inputStream.use { it.readNBytesCompat(MAX) }
                Remote(text, c.getHeaderField("ETag") ?: error(tr("nextcloud did not send a file version")))
            }
            404 -> null
            else -> fail(c)
        }
    }

    /**
     * Schreibt nur, wenn die Datei noch die Fassung [etag] hat (null: wenn es noch keine gibt).
     * false: jemand war schneller, neu lesen und zusammenführen.
     */
    fun write(path: String, text: String, etag: String?): Boolean {
        val code = request("PUT", "$files/${encPath(path)}", text.toByteArray(), "application/json",
            if (etag != null) mapOf("If-Match" to etag) else mapOf("If-None-Match" to "*")) { c ->
            c.responseCode.also { if (it !in listOf(200, 201, 204, 404, 409, 412, 423)) fail(c) }
        }
        return when (code) {
            200, 201, 204 -> true
            412, 423 -> false
            else -> throw Http(code, tr("the folder for {} does not exist", path))
        }
    }

    /** Gibt die Datei für [user] frei, lesen und ändern. */
    fun share(path: String, user: String) = request("POST", "$server/ocs/v2.php/apps/files_sharing/api/v1/shares?format=json",
        "path=${enc("/" + path.trim('/'))}&shareType=0&shareWith=${enc(user)}&permissions=3".toByteArray(), "application/x-www-form-urlencoded") { c ->
        if (c.responseCode != 200) {
            val why = runCatching { JSONObject(c.errorStream.bufferedReader().use { it.readText() }).getJSONObject("ocs").getJSONObject("meta").getString("message") }.getOrNull()
            throw Http(c.responseCode, why?.ifBlank { null } ?: tr("sharing failed (http {})", c.responseCode))
        }
    }

    /** App-Passwort auf dem Server löschen (beim Trennen). */
    fun logout() = request("DELETE", "$server/ocs/v2.php/core/apppassword") { it.responseCode }

    private fun <T> request(method: String, url: String, body: ByteArray? = null, type: String? = null, headers: Map<String, String> = emptyMap(), f: (HttpURLConnection) -> T): T =
        call(method, url, body, type, headers + ("Authorization" to "Basic " + Base64.getEncoder().encodeToString("$login:$password".toByteArray())), f)

    companion object {
        private const val MAX = 4 shl 20

        /** Anmeldung über den Browser (Login Flow v2): [url] öffnen, dann [poll], bis die Person zugestimmt hat. */
        data class Login(val url: String, val endpoint: String, val token: String)
        data class Account(val server: String, val login: String, val password: String)

        fun startLogin(server: String): Login = call("POST", "$server/index.php/login/v2", ByteArray(0)) { c ->
            if (c.responseCode != 200) throw Http(c.responseCode, tr("there is no nextcloud at that address (http {})", c.responseCode))
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val poll = j.getJSONObject("poll")
            Login(j.getString("login"), poll.getString("endpoint"), poll.getString("token"))
        }

        /** null, solange noch niemand zugestimmt hat. */
        fun poll(l: Login): Account? = call("POST", l.endpoint, "token=${enc(l.token)}".toByteArray(), "application/x-www-form-urlencoded") { c ->
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.bufferedReader().use { it.readText() }).let { Account(it.getString("server").trimEnd('/'), it.getString("loginName"), it.getString("appPassword")) }
                404 -> null
                else -> fail(c)
            }
        }

        /** Interner Name (steht im Dateipfad, bei Anmeldung per Mail ein anderer) und Anzeigename. */
        fun user(a: Account): Pair<String, String> = Nextcloud(a.server, a.login, a.password, "").run {
            request("GET", "${a.server}/ocs/v2.php/cloud/user?format=json") { c ->
                if (c.responseCode != 200) fail(c)
                val d = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONObject("ocs").getJSONObject("data")
                val id = d.getString("id")
                id to (d.optString("display-name").ifBlank { d.optString("displayname") }.ifBlank { id })
            }
        }

        /** "cloud.example.org/" → "https://cloud.example.org"; null, wenn das keine https-Adresse ist. */
        fun address(s: String): String? {
            val t = s.trim().trimEnd('/').removeSuffix("/index.php").let { if ("://" in it) it else "https://$it" }
            val u = runCatching { URL(t) }.getOrNull() ?: return null
            return t.takeIf { u.protocol == "https" && u.host.isNotEmpty() && u.userInfo == null && ' ' !in t && u.query == null }
        }

        private fun <T> call(method: String, url: String, body: ByteArray?, type: String? = null, headers: Map<String, String> = emptyMap(), f: (HttpURLConnection) -> T): T {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                // Nie mit Passwort einer Umleitung folgen
                c.instanceFollowRedirects = false
                c.requestMethod = method
                c.setRequestProperty("User-Agent", "kittylauncher")
                c.setRequestProperty("OCS-APIRequest", "true")
                c.setRequestProperty("Accept-Encoding", "identity")
                headers.forEach(c::setRequestProperty)
                if (body != null) {
                    c.doOutput = true
                    type?.let { c.setRequestProperty("Content-Type", it) }
                    c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                }
                return f(c)
            } finally { c.disconnect() }
        }

        private fun fail(c: HttpURLConnection): Nothing = throw Http(c.responseCode, when (c.responseCode) {
            401 -> tr("nextcloud no longer lets me in, please connect again")
            403 -> tr("no permission for this file")
            503 -> tr("nextcloud is in maintenance mode")
            507 -> tr("the nextcloud is full")
            else -> tr("nextcloud: http {}", c.responseCode)
        })

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        private fun encPath(p: String) = p.split('/').filter { it.isNotEmpty() }.joinToString("/", transform = ::enc)

        private fun java.io.InputStream.readNBytesCompat(max: Int): String {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = read(buf)
                if (n < 0) return out.toString("UTF-8")
                out.write(buf, 0, n)
                check(out.size() <= max) { tr("the file is too big") }
            }
        }
    }
}
