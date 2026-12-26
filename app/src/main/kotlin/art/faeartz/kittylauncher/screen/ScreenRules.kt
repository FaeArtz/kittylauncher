package art.faeartz.kittylauncher.screen

/** Rechteck in Bildschirm-Pixeln, rechts und unten ausschließlich (ohne Android, damit es testbar ist). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val empty get() = right <= left || bottom <= top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
    fun intersect(o: Box) = Box(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))
}

/** Ein Fenster, wie Android es stapelt: größeres [layer] liegt weiter oben. [pkg] null = Android verrät es nicht. */
data class Win(val pkg: String?, val layer: Int, val box: Box)

/**
 * Was Agents am Bildschirm dürfen. Reine Regeln; Lesen, Tippen und Fotografieren fragen alle hier.
 * [installs]: darf diese App ohne Androids Rückfrage installieren (Hersteller-Läden)?
 */
class ScreenRules(private val own: String, private val allApps: Boolean, private val picked: Set<String>, private val installs: (String) -> Boolean = { false }) {
    fun allowed(pkg: String?): Boolean = pkg != null && !blocked(pkg) && (allApps || pkg in picked)

    /**
     * Gesperrt, egal was eingestellt ist: hier könnte sich ein Agent selbst mehr erlauben (eigene Einstellungen,
     * Android-Rechte, Bedienungshilfen, Installieren) oder in fremde Benachrichtigungen schauen.
     */
    fun blocked(pkg: String): Boolean = pkg == own || pkg in ALWAYS_BLOCKED || BLOCKED_PARTS.any { it in pkg } || installs(pkg)

    /** Das Fenster, das eine Berührung an dieser Stelle bekäme. */
    fun windowAt(windows: List<Win>, x: Int, y: Int): Win? = windows.filter { it.box.contains(x, y) }.maxByOrNull { it.layer }

    fun mayTouch(windows: List<Win>, x: Int, y: Int): Boolean = windowAt(windows, x, y)?.let { allowed(it.pkg) } == true

    /**
     * Malanleitung fürs Bildschirmfoto, von unten nach oben: true = Ausschnitt übernehmen, false = schwarz. Was
     * kein Fenster abdeckt, bleibt schwarz.
     */
    fun mask(windows: List<Win>): List<Pair<Box, Boolean>> = windows.sortedBy { it.layer }.filter { !it.box.empty }.map { it.box to allowed(it.pkg) }

    companion object {
        private val ALWAYS_BLOCKED = setOf("android", "com.android.settings", "com.android.systemui", "com.android.vending", "com.google.android.gms", "com.android.shell")
        /** Hersteller benennen diese Pakete um (com.samsung.android.permissioncontroller …). */
        private val BLOCKED_PARTS = listOf("permissioncontroller", "packageinstaller", "credentialmanager", "devicepolicy", "managedprovisioning", "com.samsung.accessibility", "com.samsung.android.settings", "com.miui.securitycenter",
            // Läden und Verwaltungen, falls Android ihr Installationsrecht vor uns verbirgt
            "com.huawei.appmarket", "com.huawei.systemmanager", "com.sec.android.app.samsungapps", "com.xiaomi.mipicks")
    }
}

/** Das Nötigste eines Bedienelements, damit das Zusammenfassen ohne Android testbar ist. */
interface UiNode {
    val text: String?
    val label: String?
    val hint: String?
    val role: String
    val box: Box
    val visible: Boolean
    val clickable: Boolean
    val editable: Boolean
    val scrollable: Boolean
    val password: Boolean
    val checked: Boolean?
    val selected: Boolean
    val enabled: Boolean
    val children: List<UiNode>
}

class Element(val id: Int, val node: UiNode, val text: String) {
    fun map(): Map<String, Any?> = buildMap {
        put("id", id)
        put("text", text)
        if (node.role.isNotEmpty()) put("role", node.role)
        if (node.clickable) put("tap", true)
        if (node.editable) put("edit", true)
        if (node.password) put("password", true)
        if (node.scrollable) put("scroll", true)
        node.checked?.let { put("checked", it) }
        if (node.selected) put("selected", true)
        if (!node.enabled) put("disabled", true)
        put("at", listOf(node.box.centerX, node.box.centerY))
    }
}

object Outline {
    const val MAX = 250
    private const val MAX_TEXT = 600

    /**
     * Macht aus dem Baum eine kurze Liste: was man lesen, antippen, ausfüllen oder scrollen kann. Ein Knopf bekommt
     * die Texte seiner Kinder, die dafür nicht noch einmal einzeln auftauchen.
     */
    fun of(root: UiNode): List<Element> {
        val out = mutableListOf<Element>()
        fun add(n: UiNode, text: String) { if (out.size < MAX) out += Element(out.size + 1, n, text.take(MAX_TEXT)) }
        fun walk(n: UiNode, depth: Int) {
            if (out.size >= MAX || depth > 60) return
            // Unsichtbare Behälter können sichtbare Kinder haben, darum trotzdem hinein
            val own = own(n)
            val shown = n.visible && !n.box.empty
            if (shown && n.clickable && !n.scrollable && !n.editable) {
                val inside = mutableListOf<String>()
                gather(n, inside, 0)
                val separate = interactive(n)
                add(n, (listOf(own) + if (separate) emptyList() else inside).filter { it.isNotBlank() }.distinct().joinToString(" · "))
                if (!separate) return
            } else if (shown && (own.isNotBlank() || n.editable || n.scrollable)) add(n, own)
            n.children.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        return out
    }

    /** Passwörter bleiben draußen, auch als Punkte: deren Anzahl verrät die Länge. */
    fun own(n: UiNode): String = when {
        n.password -> n.hint ?: n.label ?: ""
        else -> n.text?.ifBlank { null } ?: n.label?.ifBlank { null } ?: n.hint ?: ""
    }.trim()

    private fun gather(n: UiNode, into: MutableList<String>, depth: Int) {
        if (depth > 30) return
        for (c in n.children) { if (c.visible) own(c).takeIf { it.isNotBlank() }?.let { into += it }; gather(c, into, depth + 1) }
    }

    /** Steckt in diesem Knopf noch etwas eigenes Bedienbares (Listenzeile mit Schalter)? */
    private fun interactive(n: UiNode): Boolean = n.children.any { (it.visible && (it.clickable || it.editable || it.scrollable)) || interactive(it) }
}
