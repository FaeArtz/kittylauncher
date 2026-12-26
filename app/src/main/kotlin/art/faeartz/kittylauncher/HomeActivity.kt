package art.faeartz.kittylauncher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.apps.Group
import art.faeartz.kittylauncher.apps.LaunchItem
import art.faeartz.kittylauncher.apps.Route
import art.faeartz.kittylauncher.apps.route
import android.view.KeyEvent
import art.faeartz.kittylauncher.keys.KittyActivity
import art.faeartz.kittylauncher.keys.Shortcut
import art.faeartz.kittylauncher.keys.ShortcutAction
import art.faeartz.kittylauncher.voice.Voice
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import art.faeartz.kittylauncher.ui.KittyUi
import art.faeartz.kittylauncher.ui.AppIcon
import art.faeartz.kittylauncher.ui.LinuxMark
import art.faeartz.kittylauncher.ui.Look
import art.faeartz.kittylauncher.ui.frame
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Sheet
import art.faeartz.kittylauncher.ui.stage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class HomeActivity : KittyActivity() {
    /** Im aufgeklappten Kachel-Terminal gehören Alt und Gamepad ihm, wie im großen. */
    override val isHome get() = app.terminals.open == null
    override val navigatesByGamepad get() = app.terminals.open == null
    private val shortcuts = kotlinx.coroutines.flow.MutableSharedFlow<Shortcut>(extraBufferCapacity = 8)
    private val barFocus = FocusRequester()
    private val drawerFocus = FocusRequester()
    private val pageFlips = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 8)
    private var barFocused = false

    override fun onShortcut(s: Shortcut) {
        when (s.action) {
            // Fenster öffnen geht hier wie überall
            ShortcutAction.Terminal, ShortcutAction.Files, ShortcutAction.Settings, ShortcutAction.NextTheme -> super.onShortcut(s)
            else -> shortcuts.tryEmit(s)
        }
    }

    /** Lostippen auf einer echten Tastatur landet in der Leiste, auch wenn sie nicht ausgewählt ist. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (super.dispatchKeyEvent(event)) return true
        if (event.action != KeyEvent.ACTION_DOWN || barFocused || !app.prefs.welcomed) return false
        val c = event.unicodeChar
        if (c <= ' '.code || event.isCtrlPressed || event.isMetaPressed || c and android.view.KeyCharacterMap.COMBINING_ACCENT != 0) return false
        // Erst die Leiste auswählen, dann dieselbe Taste noch einmal: so tippt das Feld selbst, ohne Buchstaben zu verlieren
        if (runCatching { barFocus.requestFocus() }.isFailure || !barFocused) return false
        return super.dispatchKeyEvent(event)
    }

    private val app get() = application as KittyApp
    /** Zählt Home-Tasten-Drücke, während der Launcher schon vorne ist: zurück zum Startbild. */
    private var homePresses by mutableIntStateOf(0)
    private var firstLoad: kotlinx.coroutines.Deferred<List<LaunchItem>>? = null
    /** Zusatz für Apps mit gleichem Namen (Paket bzw. .desktop-Datei). */
    private var hints by mutableStateOf<Map<LaunchItem, String>>(emptyMap())

    private fun isDefaultHome(): Boolean = runCatching {
        getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_HOME)
    }.getOrDefault(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses++
        fromIntent(intent)
    }

    /** Kürzel aus einem anderen Fenster (Terminal, Linux-Programm, Einstellungen). */
    private fun fromIntent(intent: Intent) {
        val action = intent.getStringExtra(SHORTCUT)?.let { n -> ShortcutAction.entries.firstOrNull { it.name == n } } ?: return
        intent.removeExtra(SHORTCUT)
        pending = Shortcut(action)
    }
    private var pending by mutableStateOf<Shortcut?>(null)

    /** Zählt erfolgreiche .owl-Importe, damit der Dialog danach wieder aufgeht. */
    private var imported by mutableIntStateOf(0)

    private var micGranted: (() -> Unit)? = null
    private val askMic = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) micGranted?.invoke()
        // Fragt Android nicht mehr (zweimal abgelehnt), passiert sonst sichtbar nichts
        else android.widget.Toast.makeText(this, "microphone permission missing: app info → permissions", android.widget.Toast.LENGTH_LONG).show()
        micGranted = null
    }

    private fun withMic(go: () -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) go()
        else { micGranted = go; askMic.launch(android.Manifest.permission.RECORD_AUDIO) }
    }

    override fun onStop() {
        // Nie weiter zuhören, wenn der Launcher nicht mehr zu sehen ist
        app.voice.cancel()
        super.onStop()
    }

    private val importWidget = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "widget.owl"
        val text = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (text == null || text.size > 2 shl 20) {
            android.widget.Toast.makeText(this, "file too big or not readable", android.widget.Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        app.widgets.catalog.import(name, String(text, Charsets.UTF_8))
        imported++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        app.prefs.skipWelcomeForExisting(app.proot.installed)
        // Apps und Favoriten-Icons schon lesen, während Compose das Fenster aufbaut
        firstLoad = app.scope.async(Dispatchers.IO) {
            app.apps.items().also { all -> art.faeartz.kittylauncher.apps.Favorites.resolve(app.prefs.favorites, all).forEach(app.apps::icon) }
        }
        fromIntent(intent)
        setContent {
            KittyUi {
                if (app.prefs.welcomed) Home()
                else art.faeartz.kittylauncher.welcome.Welcome(app) { app.prefs.finishWelcome() }
            }
        }
    }

    private enum class Tab(val label: String) { Android("android"), Linux("linux"), Termux("termux") }

    @Composable
    private fun Home() {
        val prefs = app.prefs
        val repo = app.apps
        var items by remember { mutableStateOf(repo.lastItems) }
        var query by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current.density
        val sheet = remember { Sheet(scope, density) }
        // Termux-Reiter nur, wenn Termux installiert ist
        val tabs = remember(items) { Tab.entries.filter { it != Tab.Termux || app.termux.installed } }
        val tabPager = rememberPagerState { tabs.size }
        var menuFor by remember { mutableStateOf<LaunchItem?>(null) }
        var pendingAsk by remember { mutableStateOf<String?>(null) }
        // Agent fehlt im Arch: erst fragen, dann installieren (nichts ungefragt)
        var pendingInstall by remember { mutableStateOf<Pair<Agent, String>?>(null) }
        var reload by remember { mutableIntStateOf(0) }
        var firstRows by remember { mutableIntStateOf(0) }
        var addOnPage by remember { mutableStateOf<Int?>(null) }
        // Langes Drücken auf eine freie Stelle; die Seite, auf der es war
        var homeMenu by remember { mutableStateOf<Int?>(null) }
        var resumed by remember { mutableStateOf(true) }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }
        // Geteilte Katzen: beim Zurückkommen und dann jede Minute nachsehen, was das andere Handy eingetragen hat
        LaunchedEffect(resumed) { while (resumed) { app.cats.share.now(quiet = true); delay(60_000) } }
        val focus = LocalFocusManager.current

        // Neu laden, wenn der Launcher wieder sichtbar wird: Apps installiert, Linux eingerichtet, pacman -S …
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++; resumed = true; app.updates.checkDaily() }
        LaunchedEffect(reload) {
            items = if (reload <= 1 && firstLoad != null) firstLoad!!.await().also { firstLoad = null } else withContext(Dispatchers.IO) { repo.items() }
        }
        LaunchedEffect(items, prefs.monoIcons, art.faeartz.kittylauncher.ui.Style.iconSet) {
            hints = duplicateHints(items)
            // Alle Icons vorab, damit beim Wischen keins mehr geladen werden muss
            withContext(Dispatchers.IO) { items.forEach { if (prefs.monoIcons) repo.monoIcon(it) else repo.icon(it) } }
        }

        var lastEnter by remember { mutableLongStateOf(0L) }
        fun reset() { query = ""; sheet.go(false); focus.clearFocus() }
        // Aufgeräumt wird erst, wenn die App den Launcher verdeckt, sonst blitzt vorher noch die Uhr auf
        var leaving by remember { mutableStateOf(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { leaving = false }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (leaving) { leaving = false; query = ""; sheet.snap(false); focus.clearFocus() } }
        fun open(item: LaunchItem) { leaving = true; repo.launch(this, item) }
        fun ask(text: String) {
            val agent = prefs.agent
            if (agent == null) { pendingAsk = text; return }
            // In Termux fragt die Shell selbst, ob der Agent installiert werden soll
            if (prefs.agentBackend == "arch" && !repo.agentInstalled(agent)) { pendingInstall = agent to text; return }
            leaving = true; repo.ask(this, agent, text)
        }
        // Als Standard-Launcher führt Zurück nie aus dem Launcher heraus (wie die Home-Taste: zur Uhr);
        // als normale App geöffnet verhält sich Zurück wie gewohnt.
        BackHandler(enabled = sheet.open || query.isNotEmpty() || isDefaultHome()) {
            if (sheet.open || query.isNotEmpty()) reset() else homePresses++
        }
        LaunchedEffect(homePresses) { if (homePresses > 0) { reset(); app.terminals.open = null; addOnPage = null; menuFor = null; homeMenu = null; pendingAsk = null; pendingInstall = null } }

        // Per Taste geöffnet: gleich in die Liste, sonst bleibt der Rahmen unten in der Leiste
        var byKey by remember { mutableStateOf(false) }
        LaunchedEffect(byKey, sheet.open) {
            if (byKey && sheet.open) {
                snapshotFlow { sheet.progress }.first { it > 0f }
                repeat(2) { androidx.compose.runtime.withFrameNanos {} }
                runCatching { drawerFocus.requestFocus() }
            }
            byKey = false
        }
        var showKeys by remember { mutableStateOf(false) }
        var speakNow by remember { mutableStateOf({}) }
        fun run(s: Shortcut) {
            if (s.action != ShortcutAction.Help) app.terminals.open = null
            when (s.action) {
                null -> art.faeartz.kittylauncher.apps.Favorites.resolve(prefs.favorites, items).getOrNull(s.favorite)?.let(::open)
                ShortcutAction.Apps -> { val was = sheet.open; reset(); if (!was) { sheet.go(true); byKey = true } }
                ShortcutAction.Bar -> barFocus.requestFocus()
                ShortcutAction.Agent -> pendingAsk = ""
                ShortcutAction.Speak -> speakNow()
                ShortcutAction.PageLeft -> pageFlips.tryEmit(-1)
                ShortcutAction.PageRight -> pageFlips.tryEmit(1)
                ShortcutAction.Help -> showKeys = !showKeys
                else -> {}
            }
        }
        val runNow by rememberUpdatedState(::run)
        LaunchedEffect(Unit) { shortcuts.collect { runNow(it) } }
        LaunchedEffect(pending) { pending?.let { pending = null; runNow(it) } }
        if (showKeys) ShortcutList { showKeys = false }

        fun submit(text: String) {
            when (val r = route(text, if (text.isBlank()) emptyList() else matchApps(items, text))) {
                is Route.Open -> open(r.item)
                is Route.Ask -> ask(r.text)
                is Route.Termux -> { leaving = true; repo.runInTermux(this@HomeActivity, r.command) }
                Route.Nothing -> {}
            }
        }
        val submitNow by rememberUpdatedState(::submit)
        val voice = app.voice
        fun speak() {
            if (voice.state != Voice.State.Idle) { voice.stop(); return }
            focus.clearFocus()
            // Befehle an Termux nie ungelesen ausführen, auch nicht mit "gleich abschicken"
            withMic { voice.start { said -> if (prefs.voiceSend && route(said, emptyList()) !is Route.Termux) submitNow(said) else query = said } }
        }
        SideEffect { speakNow = ::speak }
        voice.error?.let { why -> LaunchedEffect(why) {
            android.widget.Toast.makeText(this@HomeActivity, why, android.widget.Toast.LENGTH_LONG).show()
            voice.clearError()
        } }

        val matches = remember(items, query) { if (query.isBlank()) emptyList() else matchApps(items, query) }

        val pull = remember { art.faeartz.kittylauncher.ui.PullDown(64 * density) }
        val compact = art.faeartz.kittylauncher.ui.Compact.now()
        val settings = { open(LaunchItem.Settings) }
        art.faeartz.kittylauncher.ui.Backdrop.View(this, prefs.backdrop)
        art.faeartz.kittylauncher.ui.Backdrop.Veil { if (query.isNotBlank()) 1f else sheet.progress }
        Column(
            // displayCutout: außen am Flip ragen die Kameras ins Bild
            Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().imePadding()
                .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 6.dp else 12.dp)
                .draggable(rememberDraggableState { if (query.isBlank()) { pull.move(it); sheet.drag(it) } }, Orientation.Vertical,
                    onDragStarted = { pull.start(sheet.progress == 0f && query.isBlank()) },
                    onDragStopped = {
                        if (query.isBlank()) sheet.settle(it)
                        if (pull.end() && prefs.swipeDown) art.faeartz.kittylauncher.ui.Notifications.open(this@HomeActivity)
                    }),
        ) {
            val searching = query.isNotBlank()
            val searchingNow by rememberUpdatedState(searching)
            val homeShown by remember { derivedStateOf { !searchingNow && sheet.progress < 1f } }
            val drawerShown by remember { derivedStateOf { !searchingNow && sheet.progress > 0f } }
            // Die Liste ist schon aufgebaut, bevor jemand wischt, aber erst nach dem Start des Launchers
            var drawerReady by remember { mutableStateOf(false) }
            LaunchedEffect(items.isEmpty()) { if (items.isNotEmpty()) { delay(400); drawerReady = true } }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { sheet.height = it.height.coerceAtLeast(1).toFloat() }) {
                if (searching) Results(matches, query, prefs.showIcons, prefs.agent, ::open, { menuFor = it }, ::ask, Modifier.fillMaxSize())
                Column(Modifier.fillMaxSize().stage({ homeShown }) {
                    alpha = (1f - sheet.progress * 1.6f).coerceIn(0f, 1f)
                    translationY = -sheet.progress * size.height * 0.12f
                }) {
                    val placements by app.widgets.placements.collectAsState()
                    val pages = 1 + (placements.maxOfOrNull { it.page } ?: 0) + 1
                    val pager = rememberPagerState { pages }
                    LaunchedEffect(homePresses) { if (homePresses > 0) pager.animateScrollToPage(0) }
                    LaunchedEffect(pager) { pageFlips.collect { pager.animateScrollToPage((pager.targetPage + it).coerceIn(0, pager.pageCount - 1)) } }
                    // Mit einer echten Tastatur sucht sich das Fenster selbst einen Fokus, etwa hinter einem Dialog oder wenn das
                    // Kachel-Terminal zugeht. Läge er auf einer Nachbarseite, blätterte der Pager dorthin. Hinüber geht er
                    // deshalb nur, wenn er schon in den Seiten liegt (Pfeiltasten, Gamepad).
                    var pagesFocused by remember { mutableStateOf(false) }
                    val chips = prefs.look == Look.TERMINAL
                    if (chips) PageChips(pages, pager.currentPage, onPage = { scope.launch { pager.animateScrollToPage(it) } }, onSettings = settings) { sheet.go(true) }
                    // Unter dem Widget-Regal und einem aufgeklappten Terminal ruhen alle Kacheln
                    val covered = addOnPage != null || app.terminals.open != null
                    val drag = remember { art.faeartz.kittylauncher.owl.TileDrag(app.widgets) }
                    LaunchedEffect(homePresses) { if (homePresses > 0) { drag.cancel(); drag.menu = null } }
                    // Kacheln auf der ersten Seite: außer im schlichten Look immer angeboten, dort nur, wenn welche da sind
                    val grid = !compact && (prefs.look != Look.CLASSIC || placements.any { it.page == 0 })
                    art.faeartz.kittylauncher.owl.TileDragLayer(app, drag, pager, if (grid) 0 else 1, Modifier.weight(1f).fillMaxWidth().onFocusChanged { pagesFocused = it.hasFocus }) { HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page -> Box(Modifier.fillMaxSize().focusProperties { canFocus = pagesFocused || page == pager.currentPage }
                        // Kacheln und Favoriten verbrauchen ihre Berührungen selbst, hier kommt nur an, was daneben liegt
                        .pointerInput(page) { detectTapGestures(onLongPress = { homeMenu = page }) }) {
                        if (page == 0) {
                            Column(Modifier.fillMaxSize()) {
                                val seen = pager.currentPage == 0 && resumed && homeShown && !covered
                                if (!grid) Spacer(Modifier.weight(1f))
                                HomeClock(compact, seen)
                                if (grid) Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).onSizeChanged {
                                    firstRows = art.faeartz.kittylauncher.owl.gridRows(it.width / density, it.height / density)
                                }) { art.faeartz.kittylauncher.owl.WidgetPage(app, 0, visible = seen, drag) { addOnPage = 0 } }
                                else Spacer(Modifier.weight(1f))
                                Favorites(prefs.favorites.let { art.faeartz.kittylauncher.apps.Favorites.resolve(it, items) }, prefs.showIcons, compact, ::open) { menuFor = it }
                            }
                        } else {
                            art.faeartz.kittylauncher.owl.WidgetPage(app, page, visible = pager.currentPage == page && resumed && homeShown && !covered, drag) { addOnPage = page }
                        }
                    } } }
                    // Wenig Höhe: Punkte und Hinweis teilen sich eine Zeile, die auch antippbar ist
                    if (chips) Spacer(Modifier.height(8.dp))
                    else if (compact) Box(Modifier.fillMaxWidth().clickable { sheet.go(true) }.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        GearIcon(faint(), Modifier.align(Alignment.CenterStart).clickable(onClick = settings).padding(6.dp).size(16.dp))
                        PageDots(pages, pager.currentPage)
                        Text("⌃ apps", color = faint(), fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterEnd))
                    } else PageDots(pages, pager.currentPage)
                    if (!compact && !chips) Box(Modifier.fillMaxWidth()) {
                        Text("⌃ apps", color = faint(), fontFamily = Mono, fontSize = 12.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().clickable { sheet.go(true) }.padding(vertical = 8.dp))
                        GearIcon(faint(), Modifier.align(Alignment.CenterEnd).clickable(onClick = settings).padding(horizontal = 10.dp, vertical = 6.dp).size(18.dp))
                    }
                }
                if (drawerReady || drawerShown) Drawer(items, tabs, tabPager, sheet, prefs.showIcons, ::open, { menuFor = it },
                    Modifier.fillMaxSize().stage({ drawerShown }) {
                        translationY = (1f - sheet.progress) * size.height
                        alpha = (sheet.progress * 3f).coerceIn(0f, 1f)
                    }) { reload++ }
            }
            if (voice.state != Voice.State.Idle) ListeningBar(voice, ::speak) else Bar(
                query, onQuery = { query = it }, agent = prefs.agent,
                onEnter = {
                    // Hardware-Enter (Tastatur, adb) meldet "Go" zweimal kurz hintereinander: einmal reicht
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastEnter < 400) return@Bar
                    lastEnter = now
                    submit(query)
                },
                onAgent = { pendingAsk = "" }, onMic = ::speak,
                focusRequester = barFocus,
            )
        }

        addOnPage?.let { page ->
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                val rows = if (page == 0 && firstRows > 0) firstRows else art.faeartz.kittylauncher.owl.gridRows(maxWidth.value, maxHeight.value * 0.8f)
                art.faeartz.kittylauncher.owl.WidgetShelf(app, page, rows, onImport = { importWidget.launch(arrayOf("*/*")) }) { addOnPage = null }
            }
        }
        app.terminals.open?.let { art.faeartz.kittylauncher.terminal.OpenTileTerminal(app, it) }
        LaunchedEffect(imported) { if (imported > 0 && addOnPage == null) addOnPage = 1 }
        homeMenu?.let { page -> HomeMenu(onDismiss = { homeMenu = null }, onWidget = if (page == 0 && compact) null else ({ homeMenu = null; addOnPage = page })) }
        menuFor?.let { item -> ItemMenu(item, item.key in prefs.favorites, art.faeartz.kittylauncher.apps.Favorites.resolve(prefs.favorites, items).map { it.key },
            onShortcut = { s -> menuFor = null; leaving = true; if (!art.faeartz.kittylauncher.apps.AppShortcuts.start(this, s)) { leaving = false; android.widget.Toast.makeText(this, "the app did not open that", android.widget.Toast.LENGTH_SHORT).show() } },
            onDismiss = { menuFor = null }) { action ->
            menuFor = null
            when (action) {
                "fav" -> prefs.toggleFavorite(item.key)
                "hide" -> prefs.hideApp(item.key, item.key !in prefs.hiddenApps)
                "info" -> if (item is LaunchItem.AndroidApp) startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${item.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } }

        pendingAsk?.let { text -> AgentChooser(current = prefs.agent, installed = repo::agentInstalled, onDismiss = { pendingAsk = null }) { agent ->
            prefs.chooseAgent(agent)
            pendingAsk = null
            if (text.isNotBlank()) ask(text)
        } }

        pendingInstall?.let { (agent, text) -> InstallAgent(agent, onDismiss = { pendingInstall = null }) {
            pendingInstall = null
            repo.ask(this, agent, text); reset()
        } }
    }

    // ---- Teile ----

    /** Nebensächliche Schrift auf der Startseite; über einem Bild heller, sonst geht sie unter. */
    private fun faint() = if (art.faeartz.kittylauncher.ui.Backdrop.shown) Palette.foreground.copy(alpha = 0.75f) else Palette.dim

    /** Kopf im Termux-Reiter: liest ~/.shortcuts beim Öffnen neu, zeigt, was fehlt. */
    @Composable
    private fun TermuxTabHeader(active: Boolean, onRefreshed: () -> Unit) {
        var status by remember { mutableStateOf<String?>("reading ~/.shortcuts …") }
        var tick by remember { mutableIntStateOf(0) }
        // Der Reiter ist schon vor dem Hinwischen aufgebaut; Termux erst anwerfen, wenn man ihn wirklich sieht
        LaunchedEffect(tick, active) {
            if (!active) return@LaunchedEffect
            val problem = app.termux.problem()
            status = problem ?: withContext(Dispatchers.IO) { app.apps.refreshTermuxShortcuts() }
            if (problem == null) onRefreshed()
        }
        Column(Modifier.padding(bottom = 6.dp)) {
            status?.let { Text(it, color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("↻ reload", color = Palette.cyan, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.clickable { tick++ }.padding(vertical = 6.dp))
                if (status != null) Text("→ set up", color = Palette.cyan, fontFamily = Mono, fontSize = 12.sp,
                    modifier = Modifier.clickable { startActivity(art.faeartz.kittylauncher.apps.SettingsActivity.intent(this@HomeActivity, art.faeartz.kittylauncher.apps.SettingsPage.TERMUX)) }.padding(vertical = 6.dp))
            }
            Text("scripts from ~/.shortcuts, the ones in tasks/ run in the background. \"tx command\" in the bar runs a command in termux.",
                color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        }
    }

    @Composable
    private fun PageDots(count: Int, current: Int) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
            repeat(count) { i ->
                Box(Modifier.padding(horizontal = 3.dp).size(if (i == current) 7.dp else 5.dp)
                    .background(if (i == current) Palette.lilac else Palette.selection, RoundedCornerShape(50)))
            }
        }
    }

    /** Statusleiste im Terminal-Look: Seiten wie Arbeitsflächen, rechts die App-Liste. */
    @Composable
    private fun PageChips(count: Int, current: Int, onPage: (Int) -> Unit, onSettings: () -> Unit, onApps: () -> Unit) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(count) { i ->
                Text("${i + 1}", color = if (i == current) Palette.background else Palette.foreground, fontFamily = Mono, fontSize = 12.sp,
                    modifier = Modifier.background(if (i == current) Palette.lilac else Palette.surface, RoundedCornerShape(6.dp)).clickable { onPage(i) }.padding(horizontal = 10.dp, vertical = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            Text("⌃ apps", color = Palette.cyan, fontFamily = Mono, fontSize = 12.sp,
                modifier = Modifier.background(Palette.surface, RoundedCornerShape(6.dp)).clickable(onClick = onApps).padding(horizontal = 10.dp, vertical = 4.dp))
            GearIcon(Palette.cyan, Modifier.background(Palette.surface, RoundedCornerShape(6.dp)).clickable(onClick = onSettings).padding(horizontal = 9.dp, vertical = 4.dp).size(16.dp))
        }
    }

    private fun clockFormat() = DateTimeFormatter.ofPattern((if (app.prefs.clock12) "h:mm" else "HH:mm") + if (app.prefs.clockSeconds) ":ss" else "", UI_LOCALE)
    /** am/pm steht beim Datum, neben der großen Uhr ist dafür kein Platz. */
    private fun dateFormat(pattern: String) = DateTimeFormatter.ofPattern(pattern + if (app.prefs.clock12) " · a" else "", UI_LOCALE)

    /** Die Uhr im gewählten Look, im Terminal- und Pixel-Look mit dem Pixeltier daneben. */
    @Composable
    private fun HomeClock(compact: Boolean, seen: Boolean) {
        val look = app.prefs.look
        if (look == Look.CLASSIC || look == Look.NIGHT) {
            if (look == Look.NIGHT && !compact) Spacer(Modifier.height(48.dp))
            Clock(compact)
            return
        }
        var now by remember { mutableStateOf(LocalDateTime.now()) }
        LaunchedEffect(seen) { while (seen) { now = LocalDateTime.now(); delay(1_000) } }
        val pixel = look == Look.PIXEL
        val size = (if (compact) 34 else 58).let { if (app.prefs.clockSeconds) it * 0.62f else it.toFloat() }.sp
        val body = @Composable {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val style = TextStyle(fontFamily = Mono, fontSize = size, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        shadow = if (pixel) androidx.compose.ui.graphics.Shadow(Palette.pink.copy(alpha = 0.7f), androidx.compose.ui.geometry.Offset(10f, 10f), 0.1f) else null)
                    Text(now.format(clockFormat()), color = if (pixel) Palette.foreground else Palette.lilac, style = style, maxLines = 1, softWrap = false)
                    Text(now.format(dateFormat("EEE d MMMM")).lowercase(), color = if (pixel) Palette.foreground else Palette.pink, fontFamily = Mono, fontSize = if (compact) 12.sp else 15.sp,
                        style = if (pixel) TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Palette.background, androidx.compose.ui.geometry.Offset(4f, 4f), 6f)) else TextStyle.Default)
                }
                art.faeartz.kittylauncher.ui.PetView(app.prefs.pet, if (compact) 56.dp else if (pixel) 120.dp else 96.dp, awake = seen)
            }
        }
        if (pixel) { if (!compact) Spacer(Modifier.height(28.dp)); body() }
        else art.faeartz.kittylauncher.ui.Tile("clock", Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(if (compact) 84.dp else 150.dp),
            info = "week ${now.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)}", strong = true) { Box(Modifier.align(Alignment.Center)) { body() } }
    }

    @Composable
    private fun Clock(compact: Boolean) {
        var now by remember { mutableStateOf(LocalDateTime.now()) }
        LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(1_000) } }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(now.format(clockFormat()), maxLines = 1, softWrap = false, color = if (app.prefs.look == Look.NIGHT) Palette.foreground else Palette.lilac, fontFamily = Mono, fontSize = (if (compact) 36 else 72).let { if (app.prefs.clockSeconds) it * 0.7f else it.toFloat() }.sp,
                style = if (app.prefs.look == Look.NIGHT) TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Palette.lilac, blurRadius = 40f)) else TextStyle.Default)
            Text(now.format(dateFormat("EEEE, d MMMM")), color = Palette.pink, fontFamily = Mono, fontSize = if (compact) 13.sp else 16.sp)
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Favorites(favs: List<LaunchItem>, icons: Boolean, compact: Boolean, open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit) {
        if (favs.isEmpty()) {
            Text("long press an app to pin it here", color = faint(), fontFamily = Mono, fontSize = 11.sp,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(8.dp))
            return
        }
        val perRow = art.faeartz.kittylauncher.ui.Compact.perRow(favs.size, compact)
        for (row in favs.chunked(perRow)) Row(Modifier.fillMaxWidth().padding(vertical = if (compact) 2.dp else 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (item in row) {
                Column(
                    Modifier.weight(1f).combinedClickable(onClick = { open(item) }, onLongClick = { menu(item) }).padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (icons) AppIcon(item, app.apps, if (compact) 42.dp else 48.dp)
                    if (!icons || app.prefs.favoriteNames) Text(item.label, color = Palette.foreground, fontFamily = Mono, fontSize = if (icons) 10.sp else 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
            }
            repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }

    /** Reiter zum Antippen, darunter die Listen zum Hin- und Herwischen. */
    @Composable
    private fun Drawer(
        items: List<LaunchItem>, tabs: List<Tab>, pager: PagerState, sheet: Sheet, icons: Boolean,
        open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit, modifier: Modifier, onTermuxRefreshed: () -> Unit,
    ) {
        val scope = rememberCoroutineScope()
        Column(modifier) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEachIndexed { i, t ->
                    val active = i == pager.currentPage
                    Text(t.label, color = if (active) Palette.background else Palette.foreground, fontFamily = Mono, fontSize = 15.sp,
                        modifier = (if (active) Modifier.focusRequester(drawerFocus) else Modifier).background(if (active) Palette.pink else Palette.surface, RoundedCornerShape(8.dp))
                            .clickable { scope.launch { pager.animateScrollToPage(i) } }.padding(horizontal = 14.dp, vertical = 8.dp))
                }
                Spacer(Modifier.weight(1f))
                GearIcon(Palette.cyan, Modifier.clickable { open(LaunchItem.Settings) }.padding(9.dp).size(20.dp))
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().nestedScroll(sheet.nested), beyondViewportPageCount = 1, pageSpacing = 16.dp, key = { tabs[it].name }) { i ->
                DrawerTab(items, tabs[i], active = sheet.open && pager.settledPage == i, icons, open, menu, onTermuxRefreshed)
            }
        }
    }

    @Composable
    private fun DrawerTab(
        items: List<LaunchItem>, tab: Tab, active: Boolean, icons: Boolean,
        open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit, onTermuxRefreshed: () -> Unit,
    ) {
        val prefs = app.prefs
        // Nur neu sortieren, wenn sich Apps oder Gruppen ändern
        val groups by remember(items, tab) {
            derivedStateOf {
                items.filter {
                    it.key !in prefs.hiddenApps && when (tab) {
                        Tab.Android -> it is LaunchItem.AndroidApp || it is LaunchItem.Settings || it is LaunchItem.Files
                        Tab.Linux -> it is LaunchItem.LinuxApp || it is LaunchItem.Terminal
                        Tab.Termux -> it is LaunchItem.TermuxApp || it is LaunchItem.TermuxShortcut
                    }
                }.groupBy { prefs.groupOf(it) }.toSortedMap(compareBy { it.ordinal }).map { (g, l) ->
                    val sorted = l.sortedBy { it.label.lowercase() }
                    Triple(g, sorted, sorted.chunked(prefs.columns))
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (tab == Tab.Termux) TermuxTabHeader(active, onRefreshed = onTermuxRefreshed)
            if (tab == Tab.Linux && !app.proot.installed) {
                Text("Linux is not set up yet.", color = Palette.dim, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
                OutlineButton("set up") { open(LaunchItem.Terminal) }
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize()) {
                for ((group, list, rows) in groups) {
                    val key = "${tab.name}:${group.name}"
                    val closed = key in prefs.collapsed
                    item(key = "h:$key", contentType = "h") {
                        Row(Modifier.fillMaxWidth().clickable { prefs.toggleCollapsed(key) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (closed) "▸ " else "▾ ", color = Palette.pink, fontFamily = Mono, fontSize = 13.sp)
                            Text(group.label.lowercase(), color = Palette.lilac, fontFamily = Mono, fontSize = 13.sp)
                            Text("  ${list.size}", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                        }
                    }
                    if (!closed) {
                        if (icons) items(rows, key = { row -> "r:" + row.first().key }, contentType = { "r" }) { row -> IconRow(row, open, menu) }
                        else items(list, key = { it.key }, contentType = { "t" }) { TextRow(it, false, open, menu, mark = false) }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun IconRow(row: List<LaunchItem>, open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            for (item in row) {
                Column(
                    Modifier.weight(1f).combinedClickable(onClick = { open(item) }, onLongClick = { menu(item) }).padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppIcon(item, app.apps)
                    Text(item.label, color = Palette.foreground, fontFamily = Mono, fontSize = 10.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                    hints[item]?.let { Text(it, color = Palette.dim, fontFamily = Mono, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
                }
            }
            repeat(app.prefs.columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun TextRow(
        item: LaunchItem, highlight: Boolean, open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit,
        icons: Boolean = false, mark: Boolean = true,
    ) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = { open(item) }, onLongClick = { menu(item) }).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icons) { AppIcon(item, app.apps, 32.dp); Spacer(Modifier.width(12.dp)) }
            Text(item.label, color = if (highlight) Palette.pink else Palette.foreground, fontFamily = Mono, fontSize = 17.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            hints[item]?.let { Spacer(Modifier.width(8.dp)); Text(it, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (mark && item is LaunchItem.LinuxApp) { Spacer(Modifier.width(8.dp)); LinuxMark() }
        }
    }

    @Composable
    private fun Results(
        matches: List<LaunchItem>, query: String, icons: Boolean, agent: Agent?,
        open: (LaunchItem) -> Unit, menu: (LaunchItem) -> Unit, ask: (String) -> Unit, modifier: Modifier,
    ) {
        val r = route(query, matches)
        // Nah an der Leiste = wichtigster Treffer, darum von unten nach oben
        LazyColumn(modifier, reverseLayout = true) {
            item(key = "agent") {
                Row(Modifier.fillMaxWidth().clickable { ask(query.trim()) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("→ ", color = Palette.cyan, fontFamily = Mono, fontSize = 15.sp)
                    Text("ask ${agent?.label ?: "agent"}", color = if (r is Route.Ask) Palette.pink else Palette.cyan, fontFamily = Mono, fontSize = 15.sp)
                }
            }
            items(matches.take(30), key = { it.key }) { item ->
                TextRow(item, r is Route.Open && r.item == item, open, menu, icons)
            }
        }
    }

    @Composable
    private fun Bar(query: String, onQuery: (String) -> Unit, agent: Agent?, onEnter: () -> Unit, onAgent: () -> Unit, onMic: () -> Unit, focusRequester: FocusRequester) {
        Row(
            Modifier.fillMaxWidth().frame(strong = true, corner = if (app.prefs.look == Look.NIGHT) 24.dp else 10.dp).padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("❯ ", color = Palette.pink, fontFamily = Mono, fontSize = 16.sp)
            BasicTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 16.sp),
                cursorBrush = SolidColor(Palette.pink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onEnter() }),
                modifier = Modifier.weight(1f).padding(vertical = 12.dp).focusRequester(focusRequester).onFocusChanged { barFocused = it.isFocused },
                decorationBox = { inner ->
                    if (query.isEmpty()) Text("app or question…", color = Palette.dim, fontFamily = Mono, fontSize = 16.sp)
                    inner()
                },
            )
            MicIcon(Palette.cyan, Modifier.clickable(onClick = onMic).padding(10.dp).size(20.dp))
            Text(agent?.id ?: "agent", color = Palette.violet, fontFamily = Mono, fontSize = 12.sp,
                modifier = Modifier.clickable(onClick = onAgent).padding(horizontal = 10.dp, vertical = 12.dp))
        }
    }

    /** Steht statt der Leiste da, solange das Mikrofon an ist: antippen heißt fertig, × verwirft. */
    @Composable
    private fun ListeningBar(voice: Voice, onStop: () -> Unit) {
        val shape = RoundedCornerShape(10.dp)
        val thinking = voice.state == Voice.State.Thinking
        BackHandler { voice.cancel() }
        Row(Modifier.fillMaxWidth().background(Palette.surface, shape).border(1.dp, Palette.pink, shape).clickable(onClick = onStop).padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            MicIcon(if (thinking) Palette.dim else Palette.pink, Modifier.size(20.dp))
            // Balken aus Blockzeichen, passend zum Terminal-Look
            val bars = remember { mutableStateListOf<Float>() }
            LaunchedEffect(voice.level) { bars += voice.level; while (bars.size > 8) bars.removeAt(0) }
            if (!thinking) Text(bars.joinToString("") { "▁▂▃▄▅▆▇█"[(it * 7.99f).toInt().coerceIn(0, 7)].toString() }.padStart(8, '▁'),
                color = Palette.lilac, fontFamily = Mono, fontSize = 14.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 10.dp))
            Text(voice.partial.ifEmpty { if (thinking) "one moment…" else "listening, tap when done" }, color = if (voice.partial.isEmpty()) Palette.dim else Palette.foreground,
                fontFamily = Mono, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 14.dp))
            Text("×", color = Palette.foreground, fontFamily = Mono, fontSize = 20.sp, modifier = Modifier.clickable { voice.cancel() }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }

    @Composable
    private fun MicIcon(color: Color, modifier: Modifier) {
        androidx.compose.foundation.Canvas(modifier.semantics { contentDescription = "speak" }) {
            val u = size.width / 20f
            val line = androidx.compose.ui.graphics.drawscope.Stroke(1.8f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            fun at(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * u, y * u)
            drawRoundRect(color, at(7f, 1.5f), androidx.compose.ui.geometry.Size(6 * u, 10.5f * u), androidx.compose.ui.geometry.CornerRadius(3 * u))
            drawArc(color, 0f, 180f, false, at(4f, 3.5f), androidx.compose.ui.geometry.Size(12 * u, 12 * u), style = line)
            drawLine(color, at(10f, 15.5f), at(10f, 18.5f), 1.8f * u, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color, at(7f, 18.5f), at(13f, 18.5f), 1.8f * u, androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }

    /** Zahnrad zu den Einstellungen des Launchers. */
    @Composable
    private fun GearIcon(color: Color, modifier: Modifier) {
        androidx.compose.foundation.Canvas(modifier.semantics { contentDescription = "settings" }) {
            val u = size.width / 20f
            drawCircle(color, 5.6f * u, center, style = androidx.compose.ui.graphics.drawscope.Stroke(2.4f * u))
            repeat(8) { i ->
                val a = i * Math.PI / 4
                val to = androidx.compose.ui.geometry.Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                drawLine(color, center + to * (6.4f * u), center + to * (9.4f * u), 3f * u)
            }
        }
    }

    @Composable
    private fun ItemMenu(item: LaunchItem, favorite: Boolean, shown: List<String>, onShortcut: (android.content.pm.ShortcutInfo) -> Unit, onDismiss: () -> Unit, onAction: (String) -> Unit) {
        var moving by remember { mutableStateOf(false) }
        // null, solange gelesen wird
        val quick by produceState<List<art.faeartz.kittylauncher.apps.AppShortcuts.Entry>?>(null, item) {
            value = if (item is LaunchItem.AndroidApp) withContext(Dispatchers.IO) { art.faeartz.kittylauncher.apps.AppShortcuts.of(this@HomeActivity, item) } else emptyList()
        }
        Dialog(onDismissRequest = onDismiss) {
            Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp)).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(item, app.apps, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(item.label, color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp)
                }
                Spacer(Modifier.height(12.dp))
                if (moving) {
                    val now = app.prefs.groupOf(item)
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        for (g in Group.entries) MenuEntry((if (g == now) "● " else "○ ") + g.label.lowercase(), color = if (g == now) Palette.pink else Palette.foreground) {
                            app.prefs.moveApp(item.key, g.takeIf { it != item.group }); onDismiss()
                        }
                    }
                    return@Column
                }
                quick?.takeIf { it.isNotEmpty() }?.let { list ->
                    for (s in list) Row(Modifier.fillMaxWidth().clickable { onShortcut(s.info) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp)) { s.icon?.let { androidx.compose.foundation.Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) } }
                        Text(s.label, color = Palette.cyan, fontFamily = Mono, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
                    }
                    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(Palette.selection))
                }
                if (favorite && shown.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val at = shown.indexOf(item.key)
                    if (at > 0) OutlineButton("‹ left", Palette.lilac) { app.prefs.moveFavorite(item.key, -1, shown) }
                    if (at in 0 until shown.lastIndex) OutlineButton("right ›", Palette.lilac) { app.prefs.moveFavorite(item.key, 1, shown) }
                }
                MenuEntry(if (favorite) "unpin from favorites" else "pin to favorites") { onAction("fav") }
                MenuEntry("move to…  (${app.prefs.groupOf(item).label.lowercase()})") { moving = true }
                // Die Einstellungen bleiben immer in der Liste, dort holt man Verstecktes zurück
                if (item != LaunchItem.Settings) MenuEntry(if (item.key in app.prefs.hiddenApps) "show in the app list" else "hide from the app list") { onAction("hide") }
                if (item is LaunchItem.AndroidApp) MenuEntry("app info") { onAction("info") }
            }
        }
    }

    /** Langes Drücken auf eine freie Stelle der Startseite. */
    @Composable
    private fun HomeMenu(onDismiss: () -> Unit, onWidget: (() -> Unit)?) {
        fun page(p: art.faeartz.kittylauncher.apps.SettingsPage?) { onDismiss(); startActivity(art.faeartz.kittylauncher.apps.SettingsActivity.intent(this, p)) }
        Dialog(onDismissRequest = onDismiss) {
            Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp)).padding(16.dp)) {
                Text("home screen", color = Palette.lilac, fontFamily = Mono, fontSize = 16.sp, modifier = Modifier.padding(bottom = 6.dp))
                onWidget?.let { MenuEntry("add a widget", onClick = it) }
                MenuEntry("look and background") { page(art.faeartz.kittylauncher.apps.SettingsPage.LOOK) }
                MenuEntry("colors and icons") { page(art.faeartz.kittylauncher.apps.SettingsPage.COLORS) }
                MenuEntry("clock, apps and gestures") { page(art.faeartz.kittylauncher.apps.SettingsPage.HOME) }
                MenuEntry("all settings") { page(null) }
            }
        }
    }

    @Composable
    private fun ShortcutList(onDismiss: () -> Unit) {
        Dialog(onDismissRequest = onDismiss) {
            Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp))
                .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp)) {
                Text("shortcuts", color = Palette.lilac, fontFamily = Mono, fontSize = 17.sp)
                Text("super + key anywhere in kittylauncher, or alt + key on this screen.", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
                @Composable fun line(key: String, button: String?, label: String) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(key, color = Palette.pink, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.width(48.dp))
                    Text(button.orEmpty(), color = Palette.cyan, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.width(64.dp))
                    Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp)
                }
                line("key", "gamepad", "")
                for (a in ShortcutAction.entries) line(a.key, a.button, a.label)
                line("1–6", null, "pinned app")
                line("", "A / B", "open / back")
                Text("or just start typing.", color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }

    @Composable
    private fun MenuEntry(label: String, modifier: Modifier = Modifier.fillMaxWidth(), color: Color = Palette.foreground, onClick: () -> Unit) {
        Text(label, color = color, fontFamily = Mono, fontSize = 15.sp,
            modifier = modifier.clickable(onClick = onClick).padding(vertical = 10.dp))
    }

    @Composable
    private fun InstallAgent(agent: Agent, onDismiss: () -> Unit, onInstall: () -> Unit) {
        Dialog(onDismissRequest = onDismiss) {
            Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp)).padding(16.dp)) {
                Text("install ${agent.label}?", color = Palette.lilac, fontFamily = Mono, fontSize = 17.sp)
                Text("${agent.label} is not in your Arch yet. This adds nodejs, npm and ${agent.npmPackage} (from npm) " +
                    "and updates the system (pacman -Syu). It runs in the terminal, so you see every step.",
                    color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 10.dp))
                Row {
                    MenuEntry("install", Modifier.weight(1f), Palette.pink, onInstall)
                    MenuEntry("cancel", Modifier.weight(1f), Palette.dim, onDismiss)
                }
            }
        }
    }

    @Composable
    private fun AgentChooser(current: Agent?, installed: (Agent) -> Boolean, onDismiss: () -> Unit, onChoose: (Agent) -> Unit) {
        Dialog(onDismissRequest = onDismiss) {
            Column(Modifier.background(Palette.surface, RoundedCornerShape(12.dp)).border(1.dp, Palette.selection, RoundedCornerShape(12.dp)).padding(16.dp)) {
                Text("which agent?", color = Palette.lilac, fontFamily = Mono, fontSize = 17.sp)
                Text("runs in the terminal in Arch. if it's missing, kittylauncher asks before installing it.",
                    color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
                for (a in Agent.entries) {
                    val have = remember(a) { installed(a) }
                    Column(Modifier.fillMaxWidth().clickable { onChoose(a) }.padding(vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (a == current) "● " else "○ ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
                            Text(a.label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                            if (have) Text("  installed", color = Palette.violet, fontFamily = Mono, fontSize = 10.sp)
                        }
                        Text(a.about, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 22.dp))
                    }
                }
            }
        }
    }
}
