package art.faeartz.kittylauncher.update

import org.json.JSONArray

/** Eine Version "0.2.0-beta.3"; Beta kommt vor der fertigen gleichen Nummer. */
data class Version(val parts: List<Int>, val pre: List<String>) : Comparable<Version> {
    override fun compareTo(other: Version): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val c = (parts.getOrNull(i) ?: 0).compareTo(other.parts.getOrNull(i) ?: 0)
            if (c != 0) return c
        }
        if (pre.isEmpty() || other.pre.isEmpty()) return other.pre.size.coerceAtMost(1) - pre.size.coerceAtMost(1)
        for (i in 0 until minOf(pre.size, other.pre.size)) {
            val a = pre[i].toIntOrNull(); val b = other.pre[i].toIntOrNull()
            val c = when {
                a != null && b != null -> a.compareTo(b)
                a != null -> -1
                b != null -> 1
                else -> pre[i].compareTo(other.pre[i])
            }
            if (c != 0) return c
        }
        return pre.size.compareTo(other.pre.size)
    }

    companion object {
        private val FORM = Regex("""v?(\d+(?:\.\d+){1,3})(?:-([0-9A-Za-z.-]+))?""")
        fun parse(s: String): Version? = FORM.matchEntire(s.trim())?.let { m ->
            val parts = m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
            Version(parts, m.groupValues[2].split('.').filter { it.isNotEmpty() })
        }
    }
}

/** Eine Veröffentlichung auf GitHub mit APK. */
data class Release(val tag: String, val version: Version, val notes: String, val apkUrl: String, val size: Long, val sha256: String)

object Releases {
    const val MAX_APK = 200L shl 20

    /**
     * Antwort von GitHubs /releases → Veröffentlichungen, die die App nehmen darf: kein Entwurf, eine APK über
     * https, mit Prüfsumme (GitHub nennt sie als "digest": "sha256:…"). Die Fassung für F-Droid kann sich nicht selbst
     * erneuern und zählt deshalb nicht.
     */
    fun parse(json: String): List<Release> {
        val arr = JSONArray(json)
        return (0 until arr.length()).mapNotNull { i ->
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft")) return@mapNotNull null
            val version = Version.parse(r.optString("tag_name")) ?: return@mapNotNull null
            val assets = r.optJSONArray("assets") ?: return@mapNotNull null
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { a -> a.optString("name").let { it.endsWith(".apk") && "foss" !in it } } ?: return@mapNotNull null
            val sha = apk.optString("digest").removePrefix("sha256:").lowercase()
            val url = apk.optString("browser_download_url")
            val size = apk.optLong("size")
            if (!sha.matches(Regex("[0-9a-f]{64}")) || !url.startsWith("https://") || size !in 1..MAX_APK) return@mapNotNull null
            Release(r.optString("tag_name"), version, r.optString("body").trim(), url, size, sha)
        }
    }

    /** Die neueste Veröffentlichung, wenn sie neuer ist als [current]. */
    fun newer(current: String, all: List<Release>): Release? {
        val now = Version.parse(current) ?: return null
        return all.maxByOrNull { it.version }?.takeIf { it.version > now }
    }
}
