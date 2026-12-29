package art.faeartz.kittylauncher.apps

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.gesture.Gesture
import art.faeartz.kittylauncher.ui.Backdrop
import art.faeartz.kittylauncher.ui.Corners
import art.faeartz.kittylauncher.ui.Look
import art.faeartz.kittylauncher.ui.Pet
import art.faeartz.kittylauncher.ui.Recipe
import art.faeartz.kittylauncher.ui.Style

/** Einstellungen als Compose-State, gespeichert in SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("kitty", Context.MODE_PRIVATE)

    var showIcons by mutableStateOf(sp.getBoolean("icons", true)); private set
    var agent by mutableStateOf(Agent.byId(sp.getString("agent", null))); private set
    var favorites by mutableStateOf(sp.getString("favorites", "")!!.split('\n').filter { it.isNotEmpty() }); private set
    var layout by mutableStateOf(sp.getString("layout", null) ?: if (java.util.Locale.getDefault().language == "de") "de" else "us"); private set
    var theme by mutableStateOf(sp.getString("theme", "finn-term")!!); private set
    fun chooseTheme(id: String) { theme = id; sp.edit().putString("theme", id).apply() }
    /** Rezept des eigenen Themes; null, solange keins gemischt wurde. */
    var ownTheme by mutableStateOf(Recipe.parse(sp.getString("ownTheme", null))); private set
    fun saveOwnTheme(r: Recipe) { ownTheme = r; sp.edit().putString("ownTheme", r.toString()).apply() }
    var deepBlack by mutableStateOf(sp.getBoolean("deepBlack", false)); private set
    fun chooseDeepBlack(on: Boolean) { deepBlack = on; sp.edit().putBoolean("deepBlack", on).apply() }
    var corners by mutableStateOf(Corners.byId(sp.getString("corners", null))); private set
    fun chooseCorners(c: Corners) { corners = c; Style.corners = c; sp.edit().putString("corners", c.id).apply() }
    /** Zahlen als Text, damit eine Sicherung mit falschem Typ nichts zum Absturz bringt. */
    var opacity by mutableStateOf(sp.getString("tileOpacity", null)?.toIntOrNull()?.takeIf { it in OPACITIES }); private set
    fun chooseOpacity(percent: Int?) { opacity = percent; Style.opacity = percent; sp.edit().putString("tileOpacity", percent?.toString()).apply() }
    /** Uhr auf der Startseite. */
    var clock12 by mutableStateOf(sp.getBoolean("clock12", false)); private set
    fun chooseClock12(on: Boolean) { clock12 = on; sp.edit().putBoolean("clock12", on).apply() }
    var clockSeconds by mutableStateOf(sp.getBoolean("clockSeconds", false)); private set
    fun chooseClockSeconds(on: Boolean) { clockSeconds = on; sp.edit().putBoolean("clockSeconds", on).apply() }
    /** Icons nebeneinander in der App-Liste. */
    var columns by mutableStateOf(sp.getString("columns", null)?.toIntOrNull()?.takeIf { it in COLUMNS } ?: 4); private set
    fun chooseColumns(n: Int) { columns = n; sp.edit().putString("columns", n.toString()).apply() }
    /** Namen unter den Favoriten; ohne Icons stehen sie immer da. */
    var favoriteNames by mutableStateOf(sp.getBoolean("favoriteNames", true)); private set
    fun chooseFavoriteNames(on: Boolean) { favoriteNames = on; sp.edit().putBoolean("favoriteNames", on).apply() }
    /** Gesten auf der Startseite, siehe [Gesture]. "swipeDown" ist der Schalter von vor beta.12. */
    var gestureDown by mutableStateOf(sp.getString("gestureDown", null) ?: if (sp.getBoolean("swipeDown", true)) Gesture.NOTIFICATIONS.id else Gesture.NONE.id); private set
    fun chooseGestureDown(g: String) { gestureDown = g; sp.edit().putString("gestureDown", g).apply() }
    var gestureTap by mutableStateOf(sp.getString("gestureTap", null) ?: Gesture.NONE.id); private set
    fun chooseGestureTap(g: String) { gestureTap = g; sp.edit().putString("gestureTap", g).apply() }
    val locks get() = Gesture.of(gestureDown) == Gesture.LOCK || Gesture.of(gestureTap) == Gesture.LOCK
    /** Rand um jede Kachel in dp, zwischen zwei Kacheln also doppelt. */
    var gap by mutableStateOf(sp.getString("tileGap", null)?.toIntOrNull()?.takeIf { it in GAPS } ?: Style.GAP); private set
    fun chooseGap(dp: Int) { gap = dp; Style.gap = dp.dp; sp.edit().putString("tileGap", dp.toString()).apply() }
    /** Rahmendicke in dp; null = wie der [Look] es vorsieht. */
    var border by mutableStateOf(sp.getString("tileBorder", null)?.toIntOrNull()?.takeIf { it in BORDERS }); private set
    fun chooseBorder(dp: Int?) { border = dp; Style.border = dp; sp.edit().putString("tileBorder", dp?.toString()).apply() }
    var glass by mutableStateOf(sp.getBoolean("tileGlass", false)); private set
    fun chooseGlass(on: Boolean) { glass = on; Style.glass = on; sp.edit().putBoolean("tileGlass", on).apply() }
    /** Sprache der Oberfläche (ui/Lang.kt), ohne Wahl Englisch. */
    var lang by mutableStateOf(art.faeartz.kittylauncher.ui.Lang.byId(sp.getString("lang", null))); private set
    fun chooseLang(context: Context, l: art.faeartz.kittylauncher.ui.Lang) { lang = l; art.faeartz.kittylauncher.ui.Lang.use(context, l); sp.edit().putString("lang", l.id).apply(); (context.applicationContext as art.faeartz.kittylauncher.KittyApp).widgets.relabel() }
    /** Aus der App-Liste ausgeblendet (Schlüssel); die Suche findet sie weiter. */
    var hiddenApps by mutableStateOf(sp.getStringSet("hidden", emptySet())!!.toSet()); private set
    fun hideApp(key: String, on: Boolean) {
        hiddenApps = if (on) hiddenApps + key else hiddenApps - key
        sp.edit().putStringSet("hidden", hiddenApps).apply()
    }
    /** Aussehen: Form, Hintergrund, App-Icons und Pixeltier (siehe ui/Look.kt). */
    var look by mutableStateOf(Look.byId(sp.getString("look", null))); private set
    var backdrop by mutableStateOf(sp.getString("backdrop", Backdrop.LOOK)!!); private set
    var monoIcons by mutableStateOf(sp.getBoolean("monoIcons", false)); private set
    /** Paketname des Icon-Packs oder null. */
    var iconPack by mutableStateOf(sp.getString("iconPack", null)); private set
    fun chooseIconPack(id: String?) { iconPack = id; sp.edit().putString("iconPack", id).apply() }
    var pet by mutableStateOf(Pet.byId(sp.getString("pet", null))); private set
    init { Style.look = look; Style.monoIcons = monoIcons; Style.pet = pet; Style.corners = corners; Style.opacity = opacity; Style.gap = gap.dp; Style.border = border; Style.glass = glass }
    fun chooseLook(l: Look) { look = l; Style.look = l; sp.edit().putString("look", l.id).apply() }
    fun chooseBackdrop(b: String) { backdrop = b; sp.edit().putString("backdrop", b).apply() }
    fun chooseMonoIcons(on: Boolean) { monoIcons = on; Style.monoIcons = on; sp.edit().putBoolean("monoIcons", on).apply() }
    fun choosePet(p: Pet) { pet = p; Style.pet = p; sp.edit().putString("pet", p.id).apply() }
    /** Tastatur- und Gamepad-Kürzel. */
    var shortcuts by mutableStateOf(sp.getBoolean("shortcuts", true)); private set
    fun chooseShortcuts(on: Boolean) { shortcuts = on; sp.edit().putBoolean("shortcuts", on).apply() }
    /** Bildschirmtastatur lernt nichts aus Terminal und Linux-Fenstern (wayland/RawInput.kt). */
    var privateKeyboard by mutableStateOf(sp.getBoolean("privateKeyboard", false)); private set
    fun choosePrivateKeyboard(on: Boolean) { privateKeyboard = on; sp.edit().putBoolean("privateKeyboard", on).apply() }
    /** Mikrofon in der Leiste: Erkennung des Handys oder Whisper ohne Netz. */
    var voiceEngine by mutableStateOf(sp.getString("voiceEngine", "phone")!!); private set
    var voiceModel by mutableStateOf(sp.getString("voiceModel", null)); private set
    /** "" = Sprache des Handys, "detect" = selbst erkennen, sonst z. B. "de-DE". */
    var voiceLanguage by mutableStateOf(sp.getString("voiceLanguage", "")!!); private set
    /** Gesprochenes gleich abschicken statt erst in die Leiste. */
    var voiceSend by mutableStateOf(sp.getBoolean("voiceSend", false)); private set
    fun chooseVoiceEngine(v: String) { voiceEngine = v; sp.edit().putString("voiceEngine", v).apply() }
    fun chooseVoiceModel(v: String) { voiceModel = v; sp.edit().putString("voiceModel", v).apply() }
    fun chooseVoiceLanguage(v: String) { voiceLanguage = v; sp.edit().putString("voiceLanguage", v).apply() }
    fun chooseVoiceSend(v: Boolean) { voiceSend = v; sp.edit().putBoolean("voiceSend", v).apply() }
    /** Als Assistent (Power-Taste halten) gleich zuhören statt die Tastatur zu zeigen. */
    var assistListens by mutableStateOf(sp.getBoolean("assistListens", false)); private set
    fun chooseAssistListens(on: Boolean) { assistListens = on; sp.edit().putBoolean("assistListens", on).apply() }
    /** Linux-Apps (App-ID), die schon den ersten Finger als Finger bekommen statt als Maus. */
    private var touchApps = sp.getStringSet("directTouch", emptySet())!!.toSet()
    fun directTouch(appId: String) = appId in touchApps
    fun setDirectTouch(appId: String, on: Boolean) {
        if (appId.isEmpty()) return
        touchApps = if (on) touchApps + appId else touchApps - appId
        sp.edit().putStringSet("directTouch", touchApps).apply()
    }
    /** Linux-Fenster auf dem Grafikchip rechnen (nur Adreno, siehe linux/Gpu.kt). */
    var gpu by mutableStateOf(sp.getBoolean("gpu", false)); private set
    fun chooseGpu(on: Boolean) { gpu = on; sp.edit().putBoolean("gpu", on).apply() }
    /** Punkt am Icon bei neuen Benachrichtigungen ([Dots]). */
    var dots by mutableStateOf(sp.getBoolean("dots", false)); private set
    fun chooseDots(on: Boolean) { dots = on; sp.edit().putBoolean("dots", on).apply() }
    /** Aussehen der Linux-Fenster. */
    var linuxLook by mutableStateOf(art.faeartz.kittylauncher.linux.GuestLook.byId(sp.getString("linuxLook", null))); private set
    fun chooseLinuxLook(l: art.faeartz.kittylauncher.linux.GuestLook) { linuxLook = l; sp.edit().putString("linuxLook", l.id).apply() }
    /** Handy wach halten, solange Linux läuft, auch bei ausgeschaltetem Bildschirm (wayland/LinuxService.kt). */
    var stayAwake by mutableStateOf(sp.getBoolean("stayAwake", false)); private set
    fun chooseStayAwake(on: Boolean) { stayAwake = on; sp.edit().putBoolean("stayAwake", on).apply() }
    /** Ton aus Linux auf dem Handy (sound/LinuxSound.kt). */
    var sound by mutableStateOf(sp.getBoolean("sound", true)); private set
    fun chooseSound(on: Boolean) { sound = on; sp.edit().putBoolean("sound", on).apply() }
    /** Schriftgröße im Terminal (sp). */
    var termFont: Float
        get() = sp.getFloat("termFont", art.faeartz.kittylauncher.terminal.TermFont.DEFAULT)
        set(v) { sp.edit().putFloat("termFont", v).apply() }
    /** Zugeklappte Gruppen im Drawer, als "tab:Gruppe". */
    var collapsed by mutableStateOf(sp.getStringSet("collapsed", emptySet())!!.toSet()); private set

    /** Begrüßung beim ersten Start schon durch. */
    var welcomed by mutableStateOf(sp.getBoolean("welcomed", false)); private set

    /**
     * Installationen von vor der Begrüßung (Linux schon eingerichtet oder Favoriten/Agent gesetzt) gelten als
     * begrüßt, damit sie nach dem Update nicht wieder alles gefragt werden. Einmal beim Start.
     */
    fun skipWelcomeForExisting(linuxInstalled: Boolean) {
        if (welcomed || sp.contains("welcomeStep")) return
        if (linuxInstalled || sp.contains("agent") || sp.contains("favorites")) finishWelcome()
    }
    fun finishWelcome() { welcomed = true; sp.edit().putBoolean("welcomed", true).remove("welcomeStep").remove("welcomeRestored").apply() }
    /** Die Begrüßung läuft nach einer Wiederherstellung weiter, siehe Backups. */
    val welcomeRestored get() = sp.getBoolean("welcomeRestored", false)
    // welcomeStep gesetzt lassen: sonst hielte skipWelcomeForExisting die Begrüßung gleich wieder für erledigt
    fun showWelcomeAgain() { welcomed = false; sp.edit().putBoolean("welcomed", false).remove("welcomeRestored").putString("welcomeStep", "Hello").apply() }
    /** Wo die Begrüßung steht: Android startet den Launcher neu, wenn er Standard wird, dann geht es hier weiter. */
    var welcomeStep: String?
        get() = sp.getString("welcomeStep", null)
        set(v) { sp.edit().putString("welcomeStep", v).apply() }

    /** Wo Agents laufen: "arch" (Standard) oder "termux". */
    var agentBackend by mutableStateOf(sp.getString("agentBackend", "arch")!!); private set
    fun chooseAgentBackend(b: String) { agentBackend = b; sp.edit().putString("agentBackend", b).apply() }

    fun chooseIcons(on: Boolean) { showIcons = on; sp.edit().putBoolean("icons", on).apply() }
    fun chooseAgent(a: Agent?) { agent = a; sp.edit().putString("agent", a?.id).apply() }
    fun toggleFavorite(key: String) { favorites = Favorites.toggle(favorites, key); sp.edit().putString("favorites", favorites.joinToString("\n")).apply() }
    fun moveFavorite(key: String, by: Int, shown: List<String>) { favorites = Favorites.move(favorites, key, by, shown); sp.edit().putString("favorites", favorites.joinToString("\n")).apply() }
    /** Selbst verschobene Apps: Schlüssel → Gruppe. Gespeichert als "schlüssel=Gruppe". */
    var movedApps by mutableStateOf(sp.getStringSet("groups", emptySet())!!.mapNotNull { l ->
        Group.entries.firstOrNull { it.name == l.substringAfterLast('=') }?.let { l.substringBeforeLast('=') to it }
    }.toMap()); private set
    fun groupOf(item: LaunchItem): Group = movedApps[item.key] ?: item.group
    /** null = wieder automatisch. */
    fun moveApp(key: String, group: Group?) {
        movedApps = if (group == null) movedApps - key else movedApps + (key to group)
        sp.edit().putStringSet("groups", movedApps.map { (k, g) -> "$k=${g.name}" }.toSet()).apply()
    }
    fun chooseLayout(l: String) { layout = l; sp.edit().putString("layout", l).apply() }
    fun toggleCollapsed(key: String) {
        collapsed = if (key in collapsed) collapsed - key else collapsed + key
        sp.edit().putStringSet("collapsed", collapsed).apply()
    }

    companion object {
        val COLUMNS = 3..6
        val OPACITIES = listOf(40, 60, 80, 100)
        val GAPS = listOf(0, 2, 4, 7, 10)
        val BORDERS = 0..4
    }
}
