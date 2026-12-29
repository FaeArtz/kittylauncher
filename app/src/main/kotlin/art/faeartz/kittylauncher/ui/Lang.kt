package art.faeartz.kittylauncher.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * Sprache der Oberfläche. Englisch steht im Code, andere Sprachen in assets/lang/<id>.tsv; was dort fehlt, bleibt
 * englisch. Die Tabelle ist Compose-Zustand, beim Umschalten zeichnet sich darum alles neu.
 * Was Agents und Skripte lesen (purr), bleibt immer englisch.
 */
enum class Lang(val id: String, val label: String) {
    ENGLISH("en", "english"), GERMAN("de", "deutsch");

    companion object {
        var current by mutableStateOf(ENGLISH); private set
        private var texts by mutableStateOf<Map<String, String>>(emptyMap())

        fun byId(id: String?): Lang = entries.firstOrNull { it.id == id } ?: ENGLISH

        fun use(context: Context, lang: Lang) = use(lang, if (lang == ENGLISH) emptyMap() else runCatching {
            context.assets.open("lang/${lang.id}.tsv").bufferedReader().use { parse(it.readText()) }
        }.getOrDefault(emptyMap()))

        internal fun use(lang: Lang, table: Map<String, String>) { texts = table; current = lang }

        internal fun parse(tsv: String): Map<String, String> = tsv.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0].replace("\\n", "\n") to it[1].replace("\\n", "\n") } }.toMap()

        internal fun text(english: String, values: Array<out Any?>): String {
            val t = texts[english] ?: english
            if (values.isEmpty()) return t
            val out = StringBuilder()
            var from = 0
            for (v in values) {
                val at = t.indexOf("{}", from)
                if (at < 0) break
                out.append(t, from, at).append(v)
                from = at + 2
            }
            return out.append(t, from, t.length).toString()
        }
    }
}

/** [english] in der gewählten Sprache; jedes {} steht der Reihe nach für einen der [values]. */
fun tr(english: String, vararg values: Any?): String = Lang.text(english, values)

/** Sprache für Datum und Widgets, passend zur Oberfläche. */
val UI_LOCALE: Locale get() = if (Lang.current == Lang.GERMAN) Locale.GERMAN else Locale.ENGLISH

/** Datumsmuster in der Schreibweise der Sprache: "28 December", "28. Dezember". */
fun datePattern(pattern: String): String = if (Lang.current == Lang.GERMAN) pattern.replace("d MMM", "d. MMM") else pattern
