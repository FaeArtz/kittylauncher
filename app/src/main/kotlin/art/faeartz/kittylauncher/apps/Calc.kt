package art.faeartz.kittylauncher.apps

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

/** Rechnen und Umrechnen in der Leiste: "12*7", "80 + 19%", "5 km in mi". Alles andere ergibt null. */
object Calc {
    /** Ergebnis zum Zeigen und Kopieren, z. B. "84" oder "3.106856 mi". */
    fun answer(input: String, locale: Locale = Locale.getDefault()): String? {
        val q = input.trim().trimEnd('=').trim().lowercase()
        if (q.length !in 2..100 || q.none { it.isDigit() } || DATE.matches(q)) return null
        return runCatching { convert(q, locale) ?: calculate(q)?.let { show(it, locale) } }.getOrNull()
    }

    private val DATE = Regex("""\d{4}-\d{1,2}-\d{1,2}|\d{1,2}\.\d{1,2}\.\d{2,4}|\d{1,2}/\d{1,2}/\d{2,4}""")
    private val CONVERT = Regex("""^(.*?[\d)])\s*([^\d\s()]+(?:/[a-z]+)?)\s+(?:in|to|as|nach|zu|als|->|→)\s+(\S+)$""")

    private fun convert(q: String, locale: Locale): String? {
        val m = CONVERT.find(q) ?: return null
        val from = Units.of(m.groupValues[2]) ?: return null
        val to = Units.of(m.groupValues[3]) ?: return null
        if (from.kind != to.kind) return null
        val v = Parser(m.groupValues[1]).all() ?: return null
        val out = (v * from.factor + from.offset - to.offset) / to.factor
        // Nur Temperaturen gibt es unter null
        if (!out.isFinite() || (out < 0 && from.kind != "temperature")) return null
        return show(out, locale, 7) + " " + to.name
    }

    /** null, wenn es keine Rechnung ist; eine bloße Zahl ist auch keine ("2048" ist eine App). */
    private fun calculate(q: String): Double? {
        val p = Parser(q)
        return p.all()?.takeIf { p.operations > 0 && it.isFinite() }
    }

    private fun show(v: Double, locale: Locale, digits: Int = 12): String {
        if (v == 0.0) return "0"
        val round = BigDecimal(v).round(MathContext(digits, RoundingMode.HALF_UP)).stripTrailingZeros()
        val text = if (abs(v) >= 1e15 || abs(v) < 1e-9) round.toString() else round.toPlainString()
        return text.replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)
    }

    private class Parser(private val s: String) {
        private var i = 0
        var operations = 0; private set

        fun all(): Double? { val v = sum() ?: return null; skip(); return if (i == s.length) v else null }

        private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun take(vararg c: Char): Char? { skip(); return if (i < s.length && s[i] in c) s[i++] else null }
        private fun word(vararg w: String): Boolean {
            skip()
            val hit = w.firstOrNull { s.startsWith("$it ", i) } ?: return false
            i += hit.length
            return true
        }

        /** "80 + 19%" heißt überall 19 % von den 80. */
        private var percent = false

        private fun sum(): Double? {
            var v = product() ?: return null
            while (true) {
                val op = take('+', '-', '−', '–') ?: return v
                percent = false
                val r = product() ?: return null
                val by = if (percent) v * r else r
                percent = false
                v = if (op == '+') v + by else v - by
                operations++
            }
        }

        private fun product(): Double? {
            var v = power() ?: return null
            while (true) {
                val op = take('*', '×', 'x', '·', '/', '÷', ':') ?: if (word("of", "von")) '*' else return v
                val r = power() ?: return null
                percent = false
                v = if (op == '/' || op == '÷' || op == ':') v / r else v * r
                operations++
            }
        }

        private fun power(): Double? {
            if (take('-', '−') != null) return power()?.let { -it }
            var v = atom() ?: return null
            if (take('^') != null) { v = v.pow(power() ?: return null); operations++ }
            if (take('%') != null) { v /= 100; percent = true; operations++ }
            return v
        }

        private fun atom(): Double? {
            if (take('(') != null) { val v = sum() ?: return null; percent = false; return if (take(')') != null) v else null }
            skip()
            val from = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == ',')) i++
            return number(s.substring(from, i))
        }

        /** Komma und Punkt gehen beide; stehen beide da, trennt das hintere die Nachkommastellen. */
        private fun number(t: String): Double? {
            if (t.isEmpty()) return null
            val point = maxOf(t.lastIndexOf('.'), t.lastIndexOf(','))
            if (point < 0) return t.toDoubleOrNull()
            val both = '.' in t && ',' in t
            if (!both && t.count { it == t[point] } > 1) {
                // 1.000.000: nur Tausenderpunkte
                val parts = t.split(t[point])
                return if (parts.drop(1).all { it.length == 3 }) parts.joinToString("").toDoubleOrNull() else null
            }
            return (t.substring(0, point).filter { it.isDigit() }.ifEmpty { "0" } + "." + t.substring(point + 1)).toDoubleOrNull()
        }
    }
}

/** Einheiten: Wert × [factor] + [offset] ergibt die Grundeinheit der [kind]. */
class Measure(val kind: String, val name: String, val factor: Double, val offset: Double, val names: List<String>)

object Units {
    private fun u(kind: String, name: String, factor: Double, vararg more: String, offset: Double = 0.0) = Measure(kind, name, factor, offset, listOf(name.lowercase()) + more)

    private val all = listOf(
        u("length", "mm", 0.001, "millimeter", "millimeters"), u("length", "cm", 0.01, "zentimeter", "centimeter", "centimeters"),
        u("length", "m", 1.0, "meter", "meters"), u("length", "km", 1000.0, "kilometer", "kilometers"),
        u("length", "in", 0.0254, "inch", "inches", "zoll", "\""), u("length", "ft", 0.3048, "foot", "feet", "fuß", "'"),
        u("length", "yd", 0.9144, "yard", "yards"), u("length", "mi", 1609.344, "mile", "miles", "meile", "meilen"),
        u("weight", "mg", 1e-6), u("weight", "g", 0.001, "gramm", "gram", "grams"), u("weight", "kg", 1.0, "kilo", "kilogramm", "kilogram"),
        u("weight", "t", 1000.0, "tonne", "tonnen", "tonnes"), u("weight", "oz", 0.028349523125, "ounce", "ounces", "unze", "unzen"),
        u("weight", "lb", 0.45359237, "lbs", "pound", "pounds"),
        u("volume", "ml", 0.001, "milliliter"), u("volume", "l", 1.0, "liter", "litre", "liters"), u("volume", "cup", 0.2365882365, "cups"),
        u("volume", "tbsp", 0.01478676478125, "tablespoon", "tablespoons"), u("volume", "tsp", 0.00492892159375, "teaspoon", "teaspoons"),
        u("volume", "fl.oz", 0.0295735295625, "floz"), u("volume", "pt", 0.473176473, "pint", "pints"), u("volume", "gal", 3.785411784, "gallon", "gallons", "gallone", "gallonen"),
        u("temperature", "°C", 1.0, "c", "celsius", "grad"), u("temperature", "°F", 5.0 / 9, "f", "fahrenheit", offset = -160.0 / 9),
        u("temperature", "K", 1.0, "kelvin", offset = -273.15),
        u("time", "s", 1.0, "sec", "sek", "second", "seconds", "sekunde", "sekunden"), u("time", "min", 60.0, "minute", "minutes", "minuten"),
        u("time", "h", 3600.0, "std", "hour", "hours", "stunde", "stunden"), u("time", "days", 86400.0, "d", "day", "tag", "tage", "tagen"),
        u("time", "weeks", 604800.0, "week", "woche", "wochen"),
        u("speed", "km/h", 1 / 3.6, "kmh", "kph"), u("speed", "mph", 0.44704), u("speed", "m/s", 1.0), u("speed", "kn", 0.514444444444, "knots", "knoten"),
        u("data", "B", 1.0, "byte", "bytes"), u("data", "kB", 1e3), u("data", "MB", 1e6), u("data", "GB", 1e9), u("data", "TB", 1e12),
        u("data", "KiB", 1024.0), u("data", "MiB", 1048576.0), u("data", "GiB", 1073741824.0), u("data", "TiB", 1099511627776.0),
        u("area", "m²", 1.0, "m2", "qm", "sqm"), u("area", "km²", 1e6, "km2"), u("area", "ha", 1e4, "hektar"), u("area", "sqft", 0.09290304, "ft2", "ft²"), u("area", "acre", 4046.8564224, "acres"),
    )
    private val byName = all.flatMap { x -> x.names.map { it to x } }.toMap()
    fun of(name: String): Measure? = byName[name]
}
