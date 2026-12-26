package art.faeartz.kittylauncher.icons

/**
 * Inhalt einer `appfilter.xml`: welche App welches Bild bekommt. Das Format kommt von ADW, fast alle Icon-Packs
 * bringen es mit. Gefüllt wird es Tag für Tag, damit es ohne Android zu testen ist.
 */
class AppFilter {
    private val byComponent = HashMap<String, String>()
    private val byPackage = HashMap<String, String>()
    private val calendars = HashMap<String, String>()
    private val names = HashMap<String, String>()

    /** Für Apps, die das Pack nicht kennt: Fläche dahinter, Ausschnitt, Glanz darüber, und wie klein das Icon darauf wird. */
    val backs = ArrayList<String>()
    val masks = ArrayList<String>()
    val overs = ArrayList<String>()
    var scale = 1f; private set

    val size get() = byComponent.size
    /** Manche Icons zeigen das Datum, dann sind sie morgen andere. */
    val dated get() = calendars.isNotEmpty()

    fun tag(name: String, attr: (String) -> String?) {
        when (name) {
            "item" -> {
                val c = component(attr("component") ?: return) ?: return
                val d = attr("drawable")?.takeIf { it.isNotBlank() } ?: return
                byComponent.putIfAbsent(c, d)
                byPackage.putIfAbsent(c.substringBefore('/'), d)
                names.putIfAbsent(plain(d), d)
            }
            "calendar" -> {
                val c = component(attr("component") ?: return) ?: return
                calendars.putIfAbsent(c.substringBefore('/'), attr("prefix")?.takeIf { it.isNotBlank() } ?: return)
            }
            "iconback" -> images(attr, backs)
            "iconmask" -> images(attr, masks)
            "iconupon" -> images(attr, overs)
            "scale" -> attr("factor")?.toFloatOrNull()?.let { if (it in 0.1f..1.5f) scale = it }
        }
    }

    private fun images(attr: (String) -> String?, into: MutableList<String>) {
        (listOfNotNull(attr("img")) + (1..20).mapNotNull { attr("img$it") }).filterTo(into) { it.isNotBlank() }
    }

    /** Bild einer Android-App; kennt das Pack nur einen anderen Einstieg derselben App, gilt dessen Bild. */
    fun of(pkg: String, activity: String?, day: Int): List<String> = listOfNotNull(
        calendars[pkg]?.let { "$it$day" },
        activity?.let { byComponent["$pkg/$it"] },
        byPackage[pkg],
    )

    /** Bild nach Namen, für Linux-Apps: "org.gnome.Calculator" findet "calculator". */
    fun named(vararg candidates: String?): String? = candidates.asSequence().filterNotNull()
        .flatMap { c -> val base = c.substringAfterLast('/').removeSuffix(".png").removeSuffix(".svg"); sequenceOf(base, base.substringAfterLast('.')) }
        .firstNotNullOfOrNull { n -> plain(n).takeIf { it.length > 1 }?.let(names::get) }

    fun covers(pkg: String) = pkg in byPackage || pkg in calendars

    companion object {
        /** "ComponentInfo{pkg/.Klasse}" → "pkg/pkg.Klasse"; Sammelnamen wie ":BROWSER" → null. */
        fun component(s: String): String? {
            val c = s.trim().removePrefix("ComponentInfo{").removeSuffix("}")
            val pkg = c.substringBefore('/').trim()
            val cls = c.substringAfter('/', "").trim()
            if (pkg.isEmpty() || cls.isEmpty() || ':' in pkg) return null
            return "$pkg/${if (cls.startsWith('.')) pkg + cls else cls}"
        }
        private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    }
}
