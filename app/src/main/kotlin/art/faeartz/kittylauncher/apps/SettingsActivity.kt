package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.ui.UI_LOCALE
import art.faeartz.kittylauncher.ui.Lang
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import art.faeartz.kittylauncher.ui.KittyUi
import art.faeartz.kittylauncher.ui.Themes
import art.faeartz.kittylauncher.voice.Voice
import art.faeartz.kittylauncher.screen.ScreenService
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import art.faeartz.kittylauncher.ui.frame
import androidx.lifecycle.repeatOnLifecycle
import art.faeartz.kittylauncher.linux.Packages
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.PackagePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.gesture.Gesture
import art.faeartz.kittylauncher.gesture.LockService
import art.faeartz.kittylauncher.ui.Backdrop
import art.faeartz.kittylauncher.ui.Chips
import art.faeartz.kittylauncher.ui.Corners
import art.faeartz.kittylauncher.ui.Look
import art.faeartz.kittylauncher.ui.Recipe
import art.faeartz.kittylauncher.ui.ThemeMixer
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Pet
import art.faeartz.kittylauncher.ui.PetView
import art.faeartz.kittylauncher.ui.Palette

class SettingsActivity : art.faeartz.kittylauncher.keys.KittyActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val app = application as KittyApp
        setContent { KittyUi {
            var page by rememberSaveable { mutableStateOf(SettingsPage.byId(intent.getStringExtra(PAGE))) }
            val index = rememberScrollState()
            Box(Modifier.fillMaxSize().background(Palette.background).systemBarsPadding().displayCutoutPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                val now = page
                if (now == null) Column(Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(index).padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text(tr("settings"), color = Palette.lilac, fontFamily = Mono, fontSize = 22.sp)
                    for ((group, pages) in SettingsPage.entries.groupBy { it.group }) {
                        Section(group)
                        Column(Modifier.fillMaxWidth().frame()) { for (to in pages) PageRow(to, app) { page = to } }
                    }
                } else {
                    BackHandler { page = null }
                    // key: jede Seite fängt oben an
                    key(now) {
                        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 20.dp)) {
                            Row(Modifier.fillMaxWidth().clickable { page = null }.padding(top = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("‹", color = Palette.pink, fontFamily = Mono, fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = tr("back") }.padding(end = 14.dp))
                                Text(now.label, color = Palette.lilac, fontFamily = Mono, fontSize = 22.sp)
                            }
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { Page(now, app) { page = it } }
                        }
                    }
                }
            }
        } }
    }

    companion object {
        /** Welche Seite gleich aufgeht, eine [SettingsPage.id]. */
        const val PAGE = "page"
        private val CHECKING get() = tr("asking the graphics chip…")
        fun intent(from: android.content.Context, page: SettingsPage? = null): Intent =
            Intent(from, SettingsActivity::class.java).apply { page?.let { putExtra(PAGE, it.id) } }
    }

    /** Zeile der Übersicht: worum es geht und was gerade eingestellt ist. */
    @Composable private fun PageRow(page: SettingsPage, app: KittyApp, go: () -> Unit) {
        val news = page == SettingsPage.UPDATES && app.updates.available != null || page == SettingsPage.FILES && app.handy.questions.isNotEmpty()
        Row(Modifier.fillMaxWidth().clickable(onClick = go).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(page.label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                Text(summary(page, app), color = if (news) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Text("›", color = Palette.violet, fontFamily = Mono, fontSize = 18.sp, modifier = Modifier.padding(start = 10.dp))
        }
    }

    private fun summary(page: SettingsPage, app: KittyApp): String {
        val p = app.prefs
        purrTick; termuxTick // nach dem Zurückkommen aus Androids Einstellungen neu lesen
        return when (page) {
            SettingsPage.LOOK -> listOfNotNull(p.look.label, p.pet.label.takeIf { p.look.hasPet },
                when (p.backdrop) { Backdrop.PICTURE -> tr("your picture"); Backdrop.NONE -> tr("plain background"); art.faeartz.kittylauncher.ui.OwnMotion.CHOICE -> tr("your animation"); else -> art.faeartz.kittylauncher.ui.Scene.of(p.backdrop)?.label }).joinToString(" · ")
            SettingsPage.COLORS -> (if (p.theme == Themes.WALLPAPER) tr("from wallpaper") else if (p.theme == Themes.OWN) tr("your own") else Themes.byId(p.theme)?.label ?: p.theme) + " · " +
                if (!p.showIcons) tr("no app icons") else (if (p.iconPack != null) tr("icon pack") else tr("app icons")) + if (p.monoIcons) tr(" in one color") else ""
            SettingsPage.HOME -> listOfNotNull(if (p.clock12) tr("12 hour clock") else tr("24 hour clock"), tr("{} columns", p.columns), p.hiddenApps.size.takeIf { it > 0 }?.let { tr("{} hidden", it) }).joinToString(" · ")
            SettingsPage.AGENT -> p.agent?.label ?: tr("ask every time")
            SettingsPage.MICROPHONE -> if (p.voiceEngine == Voice.OFFLINE) tr("offline (whisper)") else tr("from your phone")
            SettingsPage.KEYBOARD -> (if (p.layout == "de") tr("german") else tr("english (us)")) + if (p.shortcuts) tr(" · shortcuts on") else tr(" · shortcuts off")
            SettingsPage.LINUX -> if (!app.proot.installed) tr("not set up yet") else tr("packages · sound {}", if (p.sound) tr("on") else tr("off")) + if (gpuPossible(app)) tr(" · graphics chip {}", if (p.gpu) tr("on") else tr("off")) else ""
            SettingsPage.TERMUX -> if (!app.termux.installed) tr("not installed") else if (app.termux.permitted) tr("connected") else tr("permission missing")
            SettingsPage.FILES -> if (app.handy.questions.isNotEmpty()) tr("files are missing: delete or bring back?") else when (app.handy.mode) {
                art.faeartz.kittylauncher.files.StorageMode.OFF -> tr("off")
                art.faeartz.kittylauncher.files.StorageMode.FOLDERS -> tr("single folders")
                art.faeartz.kittylauncher.files.StorageMode.ALL -> tr("whole storage")
            }
            SettingsPage.PURR -> art.faeartz.kittylauncher.purr.Area.entries.filter { app.purrPrefs.allowed(it) }.let { on ->
                if (on.isEmpty()) tr("linux may not use your phone") else tr("linux may use: ") + on.joinToString(", ") { tr(it.label) }
            }
            SettingsPage.PERMISSIONS -> Permission.entries.mapNotNull { it.granted(app) }.let { l -> tr("{} of {} allowed", l.count { it }, l.size) }
            SettingsPage.UPDATES -> app.updates.available?.let { tr("{} is out", it.tag) } ?: tr("installed: {}", app.updates.current)
            SettingsPage.BACKUP -> tr("save or restore settings and widgets")
            SettingsPage.LAUNCHER -> tr("default launcher, welcome screens, licenses")
        }
    }

    private fun gpuPossible(app: KittyApp) = app.gpuVersion != null && art.faeartz.kittylauncher.linux.Gpu.possible()

    @Composable private fun Page(page: SettingsPage, app: KittyApp, go: (SettingsPage) -> Unit) {
        val p = app.prefs
        when (page) {
            SettingsPage.LOOK -> {
                for (l in Look.entries) Choice(l.label, l.about, p.look == l) { p.chooseLook(l) }
                if (p.look.hasPet) {
                    Section(tr("pixel pet"))
                    PetSection(app)
                }
                Section(tr("background"))
                BackgroundSection(app)
                Section(tr("tiles"))
                if (p.look != Look.PIXEL) Chips(tr("corners"), Corners.entries.map { it to it.label }, p.corners) { p.chooseCorners(it) }
                Chips(tr("how solid"), listOf<Pair<Int?, String>>(null to tr("from the look")) + Prefs.OPACITIES.map { it to "$it%" }, p.opacity) { p.chooseOpacity(it) }
                Chips(tr("gap"), Prefs.GAPS.zip(listOf("none", "small", "normal", "wide", "wider").map { tr(it) }), p.gap) { p.chooseGap(it) }
                if (p.look != Look.PIXEL) Chips(tr("frame"), listOf<Pair<Int?, String>>(null to tr("from the look")) + Prefs.BORDERS.map { it to if (it == 0) tr("none") else "$it" }, p.border) { p.chooseBorder(it) }
                if (p.look == Look.CLASSIC || p.look == Look.TERMINAL) Toggle(tr("frosted glass"), tr("blurs your picture behind the tiles. night sky always does"), p.glass) { p.chooseGlass(it) }
                Text(tr("see-through tiles show more of your background."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                Section(tr("language"))
                for (l in Lang.entries) Choice(l.label, null, p.lang == l) { p.chooseLang(this@SettingsActivity, l) }
            }
            SettingsPage.COLORS -> {
                ThemeSection(app)
                Section(tr("app icons"))
                Toggle(tr("show app icons"), tr("off = plain text list, terminal style"), p.showIcons) { p.chooseIcons(it) }
                if (p.showIcons) Toggle(tr("one color"), tr("all icons in the colors of your theme"), p.monoIcons) { p.chooseMonoIcons(it) }
                if (p.showIcons) {
                    art.faeartz.kittylauncher.icons.IconPreview(app)
                    Section(tr("icon pack"))
                    art.faeartz.kittylauncher.icons.IconPackSection(app, termuxTick, { l, a, on, tap -> Choice(l, a, on, tap) }, { l, tap -> Link(l, tap) })
                }
            }
            SettingsPage.HOME -> {
                Section(tr("clock"))
                Toggle(tr("12 hour clock"), tr("3:07 instead of 15:07"), p.clock12) { p.chooseClock12(it) }
                Toggle(tr("seconds"), tr("the clock gets a bit smaller to fit them"), p.clockSeconds) { p.chooseClockSeconds(it) }
                Section(tr("pinned apps"))
                Toggle(tr("names"), if (p.showIcons) tr("under the icons") else tr("always there while app icons are off"), p.favoriteNames) { p.chooseFavoriteNames(it) }
                Text(tr("long press a pinned app to move it."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                Section(tr("notifications"))
                // Nach dem Umweg über Androids Einstellungen neu nachsehen
                var allowed by remember { mutableStateOf(art.faeartz.kittylauncher.owl.Media.allowed(this@SettingsActivity)) }
                androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { allowed = art.faeartz.kittylauncher.owl.Media.allowed(this@SettingsActivity) }
                Toggle(tr("dots"), tr("a dot on the icon of apps with new notifications. kittylauncher only looks at which app it is, never at the text"), p.dots) {
                    p.chooseDots(it)
                    art.faeartz.kittylauncher.owl.MediaAccess.refresh()
                    if (it && !allowed) art.faeartz.kittylauncher.owl.Media.askAccess(this@SettingsActivity)
                }
                if (p.dots && !allowed) Link(tr("allow notification access, the dots need it")) { art.faeartz.kittylauncher.owl.Media.askAccess(this@SettingsActivity) }
                Section(tr("app list"))
                Chips(tr("icons per row"), Prefs.COLUMNS.map { it to "$it" }, p.columns) { p.chooseColumns(it) }
                Section(tr("gestures"))
                GestureSection(app)
                Section(tr("hidden apps"))
                HiddenApps(app)
            }
            SettingsPage.AGENT -> {
                for (a in Agent.entries) Choice(a.label, a.about, p.agent == a) { p.chooseAgent(a) }
                Choice(tr("ask every time"), tr("no default"), p.agent == null) { p.chooseAgent(null) }
                p.agent?.let { a ->
                    if (app.proot.installed) Link(tr("reinstall {} in arch", a.label)) {
                        startActivity(art.faeartz.kittylauncher.terminal.TerminalActivity.intent(this@SettingsActivity, null, a.label,
                            rootCommand = "echo '→ reinstalling ${a.label}…' && ${a.install}"))
                    }
                }
                Section(tr("power button"))
                AssistSection(app)
            }
            SettingsPage.MICROPHONE -> VoiceSection(app)
            SettingsPage.KEYBOARD -> {
                Toggle(tr("shortcuts"), tr("for a real keyboard or a gamepad. super works everywhere in kittylauncher, alt on the home screen"), p.shortcuts) { p.chooseShortcuts(it) }
                if (p.shortcuts) Link(tr("show all shortcuts")) {
                    startActivity(Intent(this@SettingsActivity, art.faeartz.kittylauncher.HomeActivity::class.java)
                        .putExtra(SHORTCUT, art.faeartz.kittylauncher.keys.ShortcutAction.Help.name).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                Section(tr("on-screen keyboard"))
                Toggle(tr("private in linux"), tr("asks your keyboard not to learn words from the terminal and linux windows. gboard then also turns off its microphone there"), p.privateKeyboard) { p.choosePrivateKeyboard(it) }
                Section(tr("keyboard layout in linux windows"))
                for ((id, label) in listOf("de" to tr("german"), "us" to tr("english (us)"))) {
                    Choice(label, null, p.layout == id) {
                        p.chooseLayout(id)
                        runCatching { Native.waylandLayout(id) }
                    }
                }
            }
            SettingsPage.LINUX -> if (!app.proot.installed) {
                Text(tr("arch linux runs inside the launcher, without root. the setup asks before it downloads anything."), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(bottom = 12.dp))
                OutlineButton(tr("set up linux")) { app.apps.launch(this, LaunchItem.Terminal) }
            } else {
                Section(tr("sound"))
                Toggle(tr("sound from linux apps"), tr("through your phone's speaker or headphones. linux doesn't get the microphone"), p.sound) { p.chooseSound(it); app.sound.apply() }
                Section(tr("in the background"))
                Toggle(tr("stay awake"), tr("linux keeps working while the screen is off, for long agent runs or downloads. uses more battery. also a button in the notification"), p.stayAwake) {
                    p.chooseStayAwake(it); art.faeartz.kittylauncher.wayland.LinuxService.refresh(app)
                }
                Section(tr("windows"))
                for (l in art.faeartz.kittylauncher.linux.GuestLook.entries) Choice(l.label, l.about, p.linuxLook == l) {
                    p.chooseLinuxLook(l); app.scope.launch(Dispatchers.IO) { app.dressLinux() }
                }
                Text(tr("restart open linux apps after changing it. your own gtk.css stays as it is"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                if (gpuPossible(app)) { Section(tr("graphics")); GpuSection(app) }
                Section(tr("packages"))
                LinuxPackages(app)
            }
            SettingsPage.TERMUX -> TermuxSection(app)
            SettingsPage.FILES -> HandySection(app)
            SettingsPage.PURR -> PurrSection(app)
            SettingsPage.UPDATES -> UpdateSection(app)
            SettingsPage.BACKUP -> art.faeartz.kittylauncher.backup.BackupSection(app, { Section(it) }) { label, hint, on, set -> Toggle(label, hint, on, set) }
            SettingsPage.PERMISSIONS -> { @Suppress("UNUSED_EXPRESSION") termuxTick; PermissionSection(app, this, go) }
            SettingsPage.LAUNCHER -> {
                Link(tr("choose default launcher")) { openAndroid(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
                Link(tr("show the welcome screens again")) {
                    p.showWelcomeAgain()
                    startActivity(Intent(this@SettingsActivity, art.faeartz.kittylauncher.HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
                Link(tr("source code and licenses")) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(art.faeartz.kittylauncher.update.Updates.REPO))) }
                }
                Text(Native.versionLine(), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 24.dp))
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun PetSection(app: KittyApp) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (pet in Pet.entries) {
                val on = app.prefs.pet == pet
                Column(
                    Modifier.border(1.dp, if (on) Palette.pink else Palette.selection, RoundedCornerShape(8.dp)).clickable { app.prefs.choosePet(pet) }.padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PetView(pet, 72.dp)
                    Text(tr(pet.label), color = if (on) Palette.pink else Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }

    @Composable private fun BackgroundSection(app: KittyApp) {
        val p = app.prefs
        val scope = rememberCoroutineScope()
        var error by remember { mutableStateOf<String?>(null) }
        // Die Bildauswahl von Android: der Launcher sieht nur das eine gewählte Bild, ohne Berechtigung
        fun take(uri: android.net.Uri?) {
            if (uri != null) scope.launch {
                error = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Backdrop.take(app, uri) } }.exceptionOrNull()?.let { tr("that picture did not work: {}", it.message) }
                if (error == null) p.chooseBackdrop(Backdrop.PICTURE)
            }
        }
        val gallery = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { take(it) }
        val files = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { take(it) }
        // Nicht jedes Gerät hat die Bildauswahl, dann die Dateiauswahl
        fun choose() {
            runCatching { gallery.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                .recoverCatching { files.launch(arrayOf("image/*")) }
                .onFailure { error = tr("this phone has no app to pick pictures") }
        }
        Choice(tr("from the look"), tr("night sky and pixel bring their own, the others are plain"), p.backdrop == Backdrop.LOOK) { p.chooseBackdrop(Backdrop.LOOK) }
        Choice(tr("plain"), tr("only the color of your theme"), p.backdrop == Backdrop.NONE) { p.chooseBackdrop(Backdrop.NONE) }
        Choice(tr("your picture"), tr("darkened a little so text stays readable"), p.backdrop == Backdrop.PICTURE) {
            if (Backdrop.file(app).isFile) p.chooseBackdrop(Backdrop.PICTURE) else choose()
        }
        if (p.backdrop == Backdrop.PICTURE) Link(tr("choose another picture")) { choose() }
        Section(tr("moving backgrounds"))
        Text(tr("they use more battery than a picture. they slow down after 20 seconds without a touch, stop after a minute, and stand still in power saving mode."),
            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
        val motion = art.faeartz.kittylauncher.ui.OwnMotion
        for (s in art.faeartz.kittylauncher.ui.Scene.entries) Choice(s.label, s.about, p.backdrop == s.id) { p.chooseBackdrop(s.id) }
        val clip = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                error = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { motion.take(app, uri) } }.exceptionOrNull()?.let { tr("that animation did not work: {}", it.message) }
                if (error == null) p.chooseBackdrop(motion.CHOICE)
            }
        }
        fun chooseClip() { runCatching { clip.launch(arrayOf("image/gif", "image/webp")) }.onFailure { error = tr("this phone has no app to pick files") } }
        Choice(tr("your animation"), tr("a gif or an animated webp, darkened a little so text stays readable"), p.backdrop == motion.CHOICE) {
            if (motion.file(app).isFile) p.chooseBackdrop(motion.CHOICE) else chooseClip()
        }
        if (p.backdrop == motion.CHOICE) Link(tr("choose another animation")) { chooseClip() }
        error?.let { Text(it, color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp) }
    }

    /** Fertige Themes und das aus dem Hintergrundbild, jeweils mit seinen Farben daneben. */
    @Composable private fun ThemeSection(app: KittyApp) {
        val wall = remember { app.themes.wallpaper() }
        val own = app.prefs.ownTheme
        for (t in Themes.ready + listOfNotNull(wall, own?.theme())) {
            val on = app.prefs.theme == t.id
            Row(Modifier.fillMaxWidth().clickable { app.themes.choose(t.id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (on) "●" else "○", color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.width(26.dp))
                Text(t.label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Row(Modifier.background(Color(t.background or Palette.OPAQUE), RoundedCornerShape(6.dp)).border(1.dp, Palette.selection, RoundedCornerShape(6.dp)).padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in listOf(t.accent, t.second, t.third, t.foreground)) Box(Modifier.size(13.dp).background(Color(c or Palette.OPAQUE), RoundedCornerShape(3.dp)))
                }
            }
        }
        if (wall == null) Text(tr("your wallpaper does not tell android its colors, so there is no wallpaper theme."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        if (app.prefs.theme == Themes.OWN && own != null) ThemeMixer(app, own)
        else if (own == null) Link(tr("mix your own")) { app.themes.mix(Recipe.like(Palette.theme), save = true) }
        Toggle(tr("deep black"), tr("a completely black background, whatever the theme"), app.prefs.deepBlack) { app.themes.chooseBlack(it) }
    }

    @Composable private fun GestureSection(app: KittyApp) {
        val p = app.prefs
        fun set(old: String, new: String, save: (String) -> Unit) {
            if (old == new) return
            val before = p.locks
            save(new)
            LockService.gestureChanged(app, before, p.locks)
        }
        GesturePick(app, tr("swipe down"), p.gestureDown) { g -> set(p.gestureDown, g, p::chooseGestureDown) }
        GesturePick(app, tr("double tap on a free spot"), p.gestureTap) { g -> set(p.gestureTap, g, p::chooseGestureTap) }
        termuxTick // nach dem Umweg über Androids Einstellungen neu nachsehen
        if (p.locks && !LockService.ready) {
            Link(tr("allow the lock gesture")) {
                LockService.setAvailable(app, true)
                openAndroid(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            Text(tr("android only lets an accessibility service lock the screen. pick \"kittylauncher lock gesture\" there. it can't read anything."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            if (HiddenService.always(this)) Text(tr("not in the list? restart your phone once."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        }
    }

    @Composable private fun GesturePick(app: KittyApp, label: String, now: String, pick: (String) -> Unit) {
        val kind = Gesture.of(now)
        Chips(label, Gesture.entries.map { it to it.label }, kind) { if (it != kind) pick(it.id) }
        if (kind != Gesture.APP) return
        var list by remember { mutableStateOf(emptyList<LaunchItem>()) }
        var open by remember { mutableStateOf(Gesture.appKey(now) == null) }
        LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { app.apps.items() }.sortedBy { it.label.lowercase() } }
        val key = Gesture.appKey(now)
        Link((list.firstOrNull { it.key == key }?.label ?: tr("no app picked yet")) + if (open) "" else tr(" · change")) { open = !open }
        if (open) for (i in list) Choice(i.label, null, i.key == key) { pick(Gesture.app(i.key)); open = false }
    }

    /** Ausgeblendete Apps, zum Zurückholen antippen. */
    @Composable private fun HiddenApps(app: KittyApp) {
        val hidden = app.prefs.hiddenApps
        if (hidden.isEmpty()) { Text(tr("none. long press an app in the list to hide it."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp); return }
        // Aus den Einstellungen heraus gestartet, kennt der Launcher seine Apps vielleicht noch nicht
        val items by produceState(app.apps.lastItems) { if (value.isEmpty()) value = withContext(Dispatchers.IO) { app.apps.items() } }
        Text(tr("the search still finds them."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        for (key in hidden.sortedBy { k -> items.firstOrNull { it.key == k }?.label?.lowercase() ?: k }) {
            Row(Modifier.fillMaxWidth().clickable { app.prefs.hideApp(key, false) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(items.firstOrNull { it.key == key }?.label ?: tr("{} (not installed)", key.substringAfter(':').substringBefore('/')), color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text(tr("[show again]"), color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp)
            }
        }
    }

    /** Welche Spracherkennung hinter dem Mikrofon in der Leiste steckt. */
    @Composable private fun VoiceSection(app: KittyApp) {
        val p = app.prefs
        val m = app.voice.models
        val phone = remember { app.voice.phoneAvailable }
        Text(tr("tap the microphone in the bar and talk. it only listens then."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        Choice(tr("from your phone"), if (phone) tr("google, samsung or whatever is set up. your voice may go to their servers") else tr("not available on this phone"),
            p.voiceEngine == Voice.PHONE) { p.chooseVoiceEngine(Voice.PHONE) }
        Choice(tr("offline (whisper)"), tr("nothing leaves your phone. needs a download, and a moment to think"), p.voiceEngine == Voice.OFFLINE) { p.chooseVoiceEngine(Voice.OFFLINE) }
        if (p.voiceEngine == Voice.OFFLINE) Column(Modifier.padding(start = 22.dp)) {
            if (!art.faeartz.kittylauncher.voice.WhisperLib.loaded) Text(tr("does not run on this phone."), color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp)
            for (model in art.faeartz.kittylauncher.voice.Model.entries) {
                val have = model in m.installed
                val loading = m.progress[model]
                val used = have && (p.voiceModel == model.id || m.installed.size == 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Choice(model.label, model.about + when {
                            loading != null -> " · ${(loading * 100).toInt()}%"
                            !have -> tr(" · tap to download")
                            else -> ""
                        }, used) { if (have) p.chooseVoiceModel(model.id) else m.download(model) { p.chooseVoiceModel(model.id) } }
                    }
                    if (have || loading != null) Text(if (have) tr("delete") else tr("stop"), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp,
                        modifier = Modifier.clickable { if (have) m.delete(model) else m.cancel(model) }.padding(10.dp))
                }
            }
            m.error?.let { Text(it, color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp) }
        }
        Text(tr("language"), color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
        // Die Sprachen, die auf dem Handy eingestellt sind, dazu Englisch
        val langs = remember {
            val l = android.content.res.Resources.getSystem().configuration.locales
            ((0 until l.size()).map { l[it] } + java.util.Locale.US).distinctBy { it.language }
        }
        for (l in langs) {
            val tag = l.toLanguageTag()
            val first = l == langs.first()
            Choice(l.getDisplayLanguage(UI_LOCALE).lowercase(), null, p.voiceLanguage == tag || first && p.voiceLanguage == "") { p.chooseVoiceLanguage(if (first) "" else tag) }
        }
        Choice(tr("work it out"), tr("short sentences can end up in the wrong language"), p.voiceLanguage == Voice.DETECT) { p.chooseVoiceLanguage(Voice.DETECT) }
        Toggle(tr("send right away"), tr("off = what you said goes into the bar first, so you can check it"), p.voiceSend) { p.chooseVoiceSend(it) }
    }

    @Composable private fun UpdateSection(app: KittyApp) {
        val u = app.updates
        if (!art.faeartz.kittylauncher.BuildConfig.SELF_UPDATE) {
            Text(tr("installed: {} · your app store brings the updates", u.current), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            return
        }
        Toggle(tr("check for updates"), tr("once a day on github, nothing gets installed until you tap"), u.auto) { u.chooseAuto(it) }
        val r = u.available
        if (r == null) Link(tr("check now")) { u.checkNow() }
        else {
            Text(tr("{} is out ({} mb)", r.tag, r.size / 1_000_000), color = Palette.lilac, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
            if (r.notes.isNotEmpty()) Text(r.notes.take(1500), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
            Text(tr("this restarts the launcher and closes running linux programs."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            Link(tr("install")) { u.install() }
        }
        Text(listOfNotNull(tr("installed: {}", u.current), u.status).joinToString(" · "), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
    }

    /** Bereich, der nach der Android-Erlaubnis eingeschaltet werden soll. */
    private var purrPending: art.faeartz.kittylauncher.purr.Area? = null
    private var purrTick by mutableIntStateOf(0)
    private val askPurr = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        purrPending?.let {
            // Basis geht auch ohne Benachrichtigungen, nur "purr notify" dann nicht
            if (granted || it == art.faeartz.kittylauncher.purr.Area.BASIS) (application as KittyApp).purrPrefs.setArea(it, true)
            // Fragt Android nicht mehr (zweimal abgelehnt), passiert sonst sichtbar nichts
            if (!granted && purrPermission(it)?.let { p -> PermissionAsk.refused(this, p) } != true) android.widget.Toast.makeText(this, tr("android permission missing: app info → permissions"), android.widget.Toast.LENGTH_LONG).show()
        }
        purrPending = null
        purrTick++
    }
    private val pickFolder = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        val pp = (application as KittyApp).purrPrefs
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        if (pp.folders.values.none { it == uri }) {
            pp.addFolder(art.faeartz.kittylauncher.purr.Purr.folderName(android.provider.DocumentsContract.getTreeDocumentId(uri), pp.folders.keys), uri)
        }
        val h = (application as KittyApp).handy
        if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) (application as KittyApp).scope.launch { h.syncNow() }
    }

    private fun purrPermission(a: art.faeartz.kittylauncher.purr.Area): String? = when (a) {
        art.faeartz.kittylauncher.purr.Area.BASIS -> if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.POST_NOTIFICATIONS else null
        art.faeartz.kittylauncher.purr.Area.LOCATION -> android.Manifest.permission.ACCESS_COARSE_LOCATION
        art.faeartz.kittylauncher.purr.Area.SENSORS -> android.Manifest.permission.ACTIVITY_RECOGNITION
        art.faeartz.kittylauncher.purr.Area.CALENDAR -> android.Manifest.permission.READ_CALENDAR
        art.faeartz.kittylauncher.purr.Area.CONTACTS -> android.Manifest.permission.READ_CONTACTS
        art.faeartz.kittylauncher.purr.Area.FILES, art.faeartz.kittylauncher.purr.Area.SCREEN -> null
    }

    /** purr: was Linux und Agents vom Handy dürfen. Alles aus, bis man es einschaltet. */
    @Composable private fun PurrSection(app: KittyApp) {
        val pp = app.purrPrefs
        @Suppress("UNUSED_EXPRESSION") purrTick
        Text(tr("\"purr\" in linux gives scripts and agents access to your phone (purr help shows everything). every area is off until you switch it on."),
            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        for (a in art.faeartz.kittylauncher.purr.Area.entries) {
            val perm = purrPermission(a)
            val granted = perm == null || androidx.core.content.ContextCompat.checkSelfPermission(this, perm) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val on = pp.allowed(a)
            val hint = tr(a.about) + (if (a == art.faeartz.kittylauncher.purr.Area.FILES) tr(" (folders under phone files)") else "") + when {
                on && !granted -> tr(" · android permission missing: switch off and on again")
                else -> ""
            }
            if (a == art.faeartz.kittylauncher.purr.Area.SCREEN) { ScreenControl(app, hint, on); continue }
            Toggle(tr(a.label), hint, on) { want ->
                if (want && !granted && perm != null) { purrPending = a; PermissionAsk.launch(askPurr, perm) }
                else pp.setArea(a, want)
            }
        }
    }

    /** Bildschirm für Agents: Schalter, Androids Bedienungshilfe, dann welche Apps. */
    @Composable private fun ScreenControl(app: KittyApp, about: String, on: Boolean) {
        val sp = app.screenPrefs
        @Suppress("UNUSED_EXPRESSION") purrTick
        Toggle(tr("screen"), about, on) { want ->
            if (want) { app.purrPrefs.setArea(art.faeartz.kittylauncher.purr.Area.SCREEN, true); ScreenService.setAvailable(this, true) }
            else ScreenService.turnOff(app)
            purrTick++
        }
        if (!on) return
        Column(Modifier.padding(start = 22.dp)) {
            Text(tr("every program in your linux can use this, not just agents. it reads, taps and types in the apps below. ") +
                tr("a bar at the top shows when that happens, tap it to stop. passwords, android's settings and permission dialogs are always off limits."),
                color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            var running by remember { mutableStateOf(ScreenService.instance != null) }
            LaunchedEffect(purrTick) { repeat(10) { running = ScreenService.instance != null; kotlinx.coroutines.delay(300) } }
            if (running) Status(true, tr("on in android"), "")
            else {
                Text(tr("one more step: switch on \"kittylauncher screen control\" in android's accessibility settings."), color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                Link(tr("open accessibility settings")) { ScreenService.setAvailable(this@SettingsActivity, true); openAndroid(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                if (HiddenService.always(this@SettingsActivity)) Text(tr("not in the list? restart your phone once."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    Text(tr("if android calls it a restricted setting: app info → ⋮ → allow restricted settings."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    Link(tr("open app info")) { openAndroid(appInfo()) }
                }
            }
            Choice(tr("only apps i pick"), tr("everything else stays invisible, also in screenshots"), !sp.allApps) { sp.chooseAll(false) }
            Choice(tr("all apps"), tr("also chats, mail and banking. a website or message can try to trick an agent into things you don't want"), sp.allApps) { sp.chooseAll(true) }
            if (!sp.allApps) AppPicker(app)
        }
    }

    @Composable private fun AppPicker(app: KittyApp) {
        val sp = app.screenPrefs
        var open by remember { mutableStateOf(false) }
        var list by remember { mutableStateOf(emptyList<LaunchItem.AndroidApp>()) }
        LaunchedEffect(Unit) {
            list = withContext(Dispatchers.IO) { app.apps.items() }.filterIsInstance<LaunchItem.AndroidApp>().distinctBy { it.packageName }
                .filter { !sp.rules.blocked(it.packageName) }.sortedBy { it.label.lowercase() }
        }
        val chosen = list.filter { it.packageName in sp.picked }
        Text(if (chosen.isEmpty()) tr("no app picked yet") else chosen.joinToString(", ") { it.label }, color = Palette.lilac, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
        Link(if (open) tr("close the list") else tr("pick apps")) { open = !open }
        if (open) for (i in list) {
            val yes = i.packageName in sp.picked
            Row(Modifier.fillMaxWidth().clickable { sp.toggle(i.packageName) }.padding(vertical = 6.dp)) {
                Text(if (yes) "[x] " else "[ ] ", color = if (yes) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
                Text(i.label, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp)
            }
        }
    }

    private val askLegacyStorage = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) PermissionAsk.refused(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        purrTick++; handyChanged()
    }

    override fun onResume() {
        super.onResume()
        // Zurück aus Androids "alle Dateien"-Seite: Recht neu prüfen, ~/handy anpassen
        purrTick++
        termuxTick++
        handyChanged()
    }

    private fun handyChanged() {
        val app = application as KittyApp
        app.scope.launch(Dispatchers.IO) { runCatching { app.handy.applyLinks() } }
    }

    /** Wie Handy-Dateien im Linux erscheinen, und welche Ordner freigegeben sind (auch für purr). */
    @Composable private fun HandySection(app: KittyApp) {
        val h = app.handy
        val pp = app.purrPrefs
        @Suppress("UNUSED_EXPRESSION") purrTick
        val scope = rememberCoroutineScope()
        Choice(tr("off"), tr("/sdcard only shows what linux created there itself (download, documents, pictures …)"),
            h.mode == art.faeartz.kittylauncher.files.StorageMode.OFF) { h.choose(art.faeartz.kittylauncher.files.StorageMode.OFF) }
        Choice(tr("single folders"), tr("shared folders are copied to ~/phone/<folder> and synced every minute while linux runs. needs the space twice."),
            h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) { h.choose(art.faeartz.kittylauncher.files.StorageMode.FOLDERS) }
        val granted = h.allFilesGranted()
        Choice(tr("whole storage"), tr("android's \"all files access\": ~/phone points straight to /sdcard, no copy. every linux program and agent can then read, change and delete all of it") +
            if (h.mode == art.faeartz.kittylauncher.files.StorageMode.ALL && !granted) tr(" · permission missing, tap") else "",
            h.mode == art.faeartz.kittylauncher.files.StorageMode.ALL) {
            h.choose(art.faeartz.kittylauncher.files.StorageMode.ALL)
            if (!h.allFilesGranted()) {
                if (android.os.Build.VERSION.SDK_INT >= 30) openAndroid(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:$packageName")),
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), appInfo())
                else PermissionAsk.launch(askLegacyStorage, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS || pp.allowed(art.faeartz.kittylauncher.purr.Area.FILES)) {
            Text(tr("shared folders") + if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) tr(" (in ~/phone and for purr)") else tr(" (for purr)"),
                color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            for ((name, uri) in pp.folders) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(tr("[remove]"), color = Palette.dim, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.clickable {
                        runCatching { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        pp.removeFolder(name)
                    }.padding(6.dp))
                }
            }
            if (pp.folders.isEmpty()) Text(tr("no folder shared yet"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp))
            Box(Modifier.padding(start = 16.dp)) { Link(tr("share a folder")) { runCatching { pickFolder.launch(null) }.onFailure { android.widget.Toast.makeText(this@SettingsActivity, tr("this phone has no app to pick files"), android.widget.Toast.LENGTH_LONG).show() } } }
            if (h.mode == art.faeartz.kittylauncher.files.StorageMode.FOLDERS) {
                Text(tr("removed folders: the copy in ~/phone stays, but is no longer synced."),
                    color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp))
                for ((name, q) in h.questions) {
                    Text(tr("{}: {}. nothing was deleted.", name, q.text), color = Palette.hotPink, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                    Box(Modifier.padding(start = 16.dp)) {
                        Link(tr("that's right, delete on the other side too ({})", q.count)) {
                            if (!h.running) scope.launch { h.syncNow(mapOf(name to art.faeartz.kittylauncher.files.FolderSync.Answer.Delete(q.count))) }
                        }
                    }
                    Box(Modifier.padding(start = 16.dp)) {
                        Link(tr("no, bring them back")) { if (!h.running) scope.launch { h.syncNow(mapOf(name to art.faeartz.kittylauncher.files.FolderSync.Answer.Restore)) } }
                    }
                }
                h.status?.let { Text(it, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp, top = 6.dp)) }
                Box(Modifier.padding(start = 16.dp)) {
                    Link(if (h.running) tr("syncing …") else tr("sync now")) { if (!h.running) scope.launch { h.syncNow() } }
                }
            }
        }
    }

    private var termuxTick by mutableIntStateOf(0)
    private val askTermux = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) PermissionAsk.refused(this, art.faeartz.kittylauncher.termux.Termux.PERMISSION)
        termuxTick++
    }

    /** Termux als zweites Linux: Status, Einrichtung, wo Agents laufen. Arch bleibt Standard. */
    @Composable private fun TermuxSection(app: KittyApp) {
        val t = app.termux
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { termuxTick++ } }
        val installed = remember(termuxTick) { t.installed }
        val permitted = remember(termuxTick) { t.permitted }
        var test by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        Text(tr("termux can run next to arch: \"tx command\" in the bar, agents, widget commands and ~/.shortcuts in the drawer."),
            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        Status(installed, tr("termux is installed"), tr("termux is missing (best from f-droid or github, the play version is outdated)"))
        if (!installed) return
        Status(permitted, tr("may run commands in termux"), tr("permission missing"))
        if (!permitted) OutlineButton(tr("grant permission")) { PermissionAsk.launch(askTermux, art.faeartz.kittylauncher.termux.Termux.PERMISSION) }
        Text(tr("run this once in termux so it accepts commands from kittylauncher:"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        Text(art.faeartz.kittylauncher.termux.Termux.SETUP_COMMAND, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(tr("copy"), Palette.dim) {
                getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                    android.content.ClipData.newPlainText("termux", art.faeartz.kittylauncher.termux.Termux.SETUP_COMMAND))
                android.widget.Toast.makeText(this@SettingsActivity, tr("copied"), android.widget.Toast.LENGTH_SHORT).show()
            }
            OutlineButton(tr("open termux"), Palette.dim) { t.openSession(this@SettingsActivity, null, "termux") }
        }
        if (permitted) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton(tr("test connection")) {
                    test = "…"
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { t.run("echo ok; uname -m", 10.0) }
                        test = if (r.code == 0 && r.out.startsWith("ok")) tr("✓ termux answers ({})", r.out.lines().getOrNull(1).orEmpty()) else "✗ ${r.err.ifBlank { "code ${r.code}" }}"
                    }
                }
            }
            test?.let { Text(it, color = if (it.startsWith("✓")) Palette.lilac else Palette.hotPink, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        Text(tr("agents run in"), color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
        val p = app.prefs
        Choice("arch", tr("default, claude code, opencode and codex all work there"), p.agentBackend == "arch") { p.chooseAgentBackend("arch") }
        Choice("termux", tr("asks the first time whether to install nodejs + agent. not every agent works in termux"), p.agentBackend == "termux") { p.chooseAgentBackend("termux") }
    }

    @Composable private fun Status(ok: Boolean, yes: String, no: String) {
        Text(if (ok) "✓ $yes" else "✗ $no", color = if (ok) Palette.lilac else Palette.hotPink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
    }

    /** Haken = installiert. Ändern öffnet ein Terminal mit pacman bzw. kitty-aur; pacman fragt dort selbst nach. */
    @Composable private fun LinuxPackages(app: KittyApp) {
        val groups = app.packageGroups
        var installed by remember { mutableStateOf(emptySet<String>()) }
        var selected by remember { mutableStateOf(emptySet<String>()) }
        // Bei jedem Zurückkommen neu lesen: nach dem Terminal hat sich die Datenbank geändert
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        LaunchedEffect(owner) {
            owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                val now = withContext(Dispatchers.IO) { Packages.installed(app.proot.rootfs, groups) }
                installed = now
                selected = now
            }
        }
        Text(tr("checked = installed. uncheck to remove a package."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        PackagePicker(groups, selected, installed) { selected = it }
        val add = selected - installed
        val remove = installed - selected
        if (add.isNotEmpty() || remove.isNotEmpty()) {
            val summary = listOfNotNull(
                add.takeIf { it.isNotEmpty() }?.let { "+ " + it.sorted().joinToString(" ") },
                remove.takeIf { it.isNotEmpty() }?.let { "− " + it.sorted().joinToString(" ") },
            ).joinToString("\n")
            Text(summary, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("discard"), Palette.dim) { selected = installed }
                OutlineButton(tr("apply in terminal")) {
                    // Als root vor der Shell, mit frischer Datenbank (sonst 404 bei veralteten Paketen)
                    val command = "pacman -Sy && " + Packages.command(add, remove, groups, confirm = true)
                    startActivity(art.faeartz.kittylauncher.terminal.TerminalActivity.intent(this@SettingsActivity, null, "packages", rootCommand = command))
                }
            }
        }
    }

    @Composable private fun AssistSection(app: KittyApp) {
        val assist = art.faeartz.kittylauncher.bar.AssistActivity
        // Nach dem Zurückkommen aus Androids Einstellungen neu fragen
        val chosen = remember(termuxTick) { assist.chosen(this) }
        Text(if (chosen) tr("kittylauncher is your assistant app. hold the power button and the bar opens over whatever you are doing. on some phones you first have to set the button to open the assistant.")
            else tr("choose kittylauncher as assistant app, and holding the power button opens the bar over any app. it does not read your screen."),
            color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        Link(if (chosen) tr("change the assistant app") else tr("choose the assistant app")) { assist.openChoice(this) }
        Toggle(tr("listen right away"), tr("the microphone starts by itself when the bar opens this way. off = keyboard"), app.prefs.assistListens) { app.prefs.chooseAssistListens(it) }
    }

    @Composable private fun GpuSection(app: KittyApp) {
        val gpu = art.faeartz.kittylauncher.linux.Gpu
        var status by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        Toggle(tr("use the graphics chip"), status ?: tr("experimental: 3D, videos and browsers in linux windows run on the phone's GPU. restart open linux apps after changing it"), app.prefs.gpu) { on ->
            if (!on) { app.prefs.chooseGpu(false); status = null; return@Toggle }
            if (status == CHECKING) return@Toggle
            status = CHECKING
            scope.launch {
                val packages = withContext(Dispatchers.IO) { gpu.packagesInstalled(app.proot.rootfs) }
                if (!packages) {
                    status = tr("needs {} in linux, switch it on again when they are installed", gpu.PACKAGES.joinToString(tr(" and ")))
                    startActivity(art.faeartz.kittylauncher.terminal.TerminalActivity.intent(this@SettingsActivity, null, "graphics",
                        rootCommand = "pacman -Syu --needed ${gpu.PACKAGES.joinToString(" ")}"))
                    return@launch
                }
                // Erst wenn der Treiber den Chip wirklich findet: sonst starteten manche Apps gar nicht mehr
                val r = withContext(Dispatchers.IO) {
                    runCatching { app.installGpu(app.proot.rootfs); app.proot.prepare(); gpu.check(app.proot) }
                        .getOrElse { art.faeartz.kittylauncher.linux.Gpu.Check(false, it.message ?: tr("could not install the driver")) }
                }
                app.prefs.chooseGpu(r.ok)
                status = if (r.ok) tr("on: {}. restart open linux apps", r.text) else tr("stays off: {}", r.text)
            }
        }
    }

    @Composable private fun Section(label: String) {
        Text(label, color = Palette.pink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
    }

    @Composable private fun Toggle(label: String, hint: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { set(!on) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                Text(hint, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            }
            Text(if (on) tr("[on]") else tr("[off]"), color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 15.sp)
        }
    }

    @Composable private fun Choice(label: String, hint: String?, selected: Boolean, pick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(vertical = 8.dp)) {
            Text(if (selected) "● " else "○ ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
            Column {
                Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
                if (hint != null) Text(hint, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            }
        }
    }

    @Composable private fun Link(label: String, go: () -> Unit) {
        Text("→ $label", color = Palette.cyan, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable(onClick = go).padding(vertical = 10.dp))
    }
}
