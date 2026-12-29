package art.faeartz.kittylauncher.owl

import android.content.Context
import art.faeartz.kittylauncher.ui.Lang

/**
 * Übersetzt die eingebauten Widgets beim Laden: assets/lang/widgets-<id>.tsv nennt Datei, Stelle im Quelltext und
 * Ersatz. Widgets aus dem Store und eigene bleiben, wie ihre Autorin sie geschrieben hat.
 */
object WidgetLang {
    private var loaded: Pair<Lang, List<List<String>>>? = null

    fun of(context: Context, file: String, src: String): String {
        val lang = Lang.current
        if (lang == Lang.ENGLISH) return src
        val table = loaded?.takeIf { it.first == lang }?.second ?: runCatching {
            context.assets.open("lang/widgets-${lang.id}.tsv").bufferedReader().use { parse(it.readText()) }
        }.getOrDefault(emptyList()).also { loaded = lang to it }
        return put(src, table, file.removeSuffix(".owl"))
    }

    internal fun parse(tsv: String) = tsv.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.filter { it.size == 3 }
    internal fun put(src: String, table: List<List<String>>, name: String) =
        table.filter { it[0] == name }.fold(src) { s, (_, from, to) -> s.replace(from, to) }
}
