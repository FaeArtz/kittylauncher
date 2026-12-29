package art.faeartz.kittylauncher.welcome

import art.faeartz.kittylauncher.apps.appInfo
import art.faeartz.kittylauncher.apps.notificationPage
import art.faeartz.kittylauncher.apps.openAndroid
import art.faeartz.kittylauncher.ui.tr
import art.faeartz.kittylauncher.ui.Lang
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.terminal.TerminalActivity
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette

/**
 * Begrüßung beim ersten Start: ein Schritt pro Seite, jeder überspringbar, alles später in den
 * Einstellungen änderbar. [onDone] merkt sich, dass sie durch ist.
 */
@Composable
fun Welcome(app: KittyApp, onDone: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(WelcomeStep.byName(app.prefs.welcomeStep)) }
    LaunchedEffect(step) { app.prefs.welcomeStep = step.name }
    val restored = remember { app.prefs.welcomeRestored }
    val next = step.next(restored)
    val context = LocalContext.current
    // Zustand, der sich außerhalb ändert (Rollen-Dialog, Systemeinstellungen): bei jedem Zurückkommen neu lesen
    var status by remember { mutableStateOf(SystemStatus.read(context)) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { status = SystemStatus.read(context) }
    }

    Column(
        Modifier.fillMaxSize().background(Palette.background).systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Dots(step, restored)
        Spacer(Modifier.height(24.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (step != WelcomeStep.Hello) {
                Text(step.title, color = Palette.lilac, fontFamily = Mono, fontSize = 24.sp)
                Spacer(Modifier.height(12.dp))
                if (restored && step == WelcomeStep.steps(true)[1]) Body(tr("your backup is back. a few things belong to this phone and are still missing."))
            }
            when (step) {
                WelcomeStep.Hello -> Hello()
                WelcomeStep.Launcher -> LauncherStep(status) { status = SystemStatus.read(context) }
                WelcomeStep.Look -> LookStep(app)
                WelcomeStep.Agent -> AgentStep(app)
                WelcomeStep.Permissions -> PermissionsStep(status) { status = SystemStatus.read(context) }
                WelcomeStep.Linux -> LinuxStep(app, onDone)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            step.previous(restored)?.let { p -> OutlineButton(tr("back"), Palette.dim) { step = p } }
            Spacer(Modifier.weight(1f))
            if (next == null) OutlineButton(tr("done")) { onDone() }
            else {
                if (step != WelcomeStep.Hello) Text(tr("skip"), color = Palette.dim, fontFamily = Mono, fontSize = 14.sp,
                    modifier = Modifier.clickable { step = next }.padding(8.dp))
                OutlineButton(if (step == WelcomeStep.Hello) tr("go") else tr("next")) { step = next }
            }
        }
    }
}

/** Was Android gerade erlaubt; nur Lesen, nichts wird gesetzt. */
data class SystemStatus(val isHome: Boolean, val notifications: Boolean, val batteryFree: Boolean) {
    companion object {
        fun read(context: Context): SystemStatus {
            val roles = context.getSystemService(RoleManager::class.java)
            val home = roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && roles.isRoleHeld(RoleManager.ROLE_HOME)
            val notify = context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
            val battery = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
            return SystemStatus(home, notify, battery)
        }
    }
}

@Composable
private fun Dots(step: WelcomeStep, restored: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in WelcomeStep.steps(restored)) {
            Box(Modifier.size(if (s == step) 10.dp else 7.dp).clip(CircleShape)
                .background(if (s.ordinal <= step.ordinal) Palette.pink else Palette.surfaceHigh))
        }
    }
}

@Composable
private fun Hello() {
    Spacer(Modifier.height(32.dp))
    Text("kittylauncher", color = Palette.lilac, fontFamily = Mono, fontSize = 34.sp)
    Text(tr(">_ hello"), color = Palette.pink, fontFamily = Mono, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(24.dp))
    Body(tr("a launcher with a real arch linux inside, no root needed."))
    Body(tr("the bar at the bottom: a few letters open apps, whole sentences go to an agent."))
    Body(tr("swipe sideways: widgets. swipe up: all apps."))
    Spacer(Modifier.height(16.dp))
    Body(tr("a few questions and you're ready. you can skip everything and change it later in the settings."), dim = true)
    val context = LocalContext.current
    val prefs = (context.applicationContext as KittyApp).prefs
    val other = if (prefs.lang == Lang.ENGLISH) Lang.GERMAN else Lang.ENGLISH
    Link(if (other == Lang.GERMAN) tr("auf deutsch umstellen") else tr("switch to english")) { prefs.chooseLang(context, other) }
    Link(tr("restore a backup")) { context.startActivity(art.faeartz.kittylauncher.apps.SettingsActivity.intent(context, art.faeartz.kittylauncher.apps.SettingsPage.BACKUP)) }
}

@Composable
private fun LauncherStep(status: SystemStatus, refresh: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    Body(tr("to make the home button lead here, kittylauncher has to be your default launcher."))
    Spacer(Modifier.height(16.dp))
    State(status.isHome, tr("is your default launcher"), tr("is not your default launcher yet"))
    Spacer(Modifier.height(16.dp))
    if (!status.isHome) {
        OutlineButton(tr("set as default")) {
            val roles = context.getSystemService(RoleManager::class.java)
            // Nach zweimal Ablehnen zeigt Android den Dialog nicht mehr: dann die Systemseite
            val intent = roles?.takeIf { it.isRoleAvailable(RoleManager.ROLE_HOME) }?.createRequestRoleIntent(RoleManager.ROLE_HOME)
            runCatching { request.launch(intent ?: Intent(Settings.ACTION_HOME_SETTINGS)) }
                .onFailure { context.openAndroid(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
        }
        Spacer(Modifier.height(8.dp))
        Link(tr("nothing happens? open the system page")) { context.openAndroid(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
    }
}

@Composable
private fun LookStep(app: KittyApp) {
    val p = app.prefs
    Body(tr("app icons, or a plain text list in terminal style?"))
    Spacer(Modifier.height(8.dp))
    Choice(tr("icons + text"), null, p.showIcons) { p.chooseIcons(true) }
    Choice(tr("text only"), null, !p.showIcons) { p.chooseIcons(false) }
    Spacer(Modifier.height(20.dp))
    Body(tr("keyboard layout for linux apps:"))
    Spacer(Modifier.height(8.dp))
    for ((id, label) in listOf("de" to tr("german"), "us" to tr("english (us)"))) {
        Choice(label, null, p.layout == id) {
            p.chooseLayout(id)
            runCatching { Native.waylandLayout(id) }
        }
    }
}

@Composable
private fun AgentStep(app: KittyApp) {
    val p = app.prefs
    Body(tr("which agent gets whole sentences from the bar? it is only installed on first use, and you get asked before."))
    Spacer(Modifier.height(8.dp))
    for (a in Agent.entries) Choice(a.label, a.about, p.agent == a) { p.chooseAgent(a) }
    Choice(tr("ask every time"), tr("no default"), p.agent == null) { p.chooseAgent(null) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsStep(status: SystemStatus, refresh: () -> Unit) {
    val context = LocalContext.current
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) (context as? android.app.Activity)?.let { art.faeartz.kittylauncher.apps.PermissionAsk.refused(it, android.Manifest.permission.POST_NOTIFICATIONS) }
        refresh()
    }
    val askBattery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    Section(tr("notifications"))
    Body(tr("for \"linux is running\" and when a linux window wants to open from the background."), dim = true)
    State(status.notifications, tr("allowed"), tr("not allowed"))
    if (!status.notifications) {
        Spacer(Modifier.height(8.dp))
        OutlineButton(tr("allow")) {
            // Vor Android 13 gibt es dafür keinen Dialog, nur die Seite
            if (Build.VERSION.SDK_INT >= 33) art.faeartz.kittylauncher.apps.PermissionAsk.launch(askNotify, android.Manifest.permission.POST_NOTIFICATIONS)
            else context.openAndroid(context.notificationPage(), context.appInfo())
        }
    }

    Section(tr("battery"))
    Body(tr("without an exception android stops linux in the background after a while."), dim = true)
    State(status.batteryFree, tr("not restricted"), tr("restricted"))
    if (!status.batteryFree) {
        Spacer(Modifier.height(8.dp))
        OutlineButton(tr("allow exception")) {
            @Suppress("BatteryLife")
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            runCatching { askBattery.launch(i) }.onFailure { context.openAndroid(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), context.appInfo()) }
        }
    }

    // Den Phantom-Process-Killer gibt es erst ab Android 12
    if (Build.VERSION.SDK_INT < 31) return
    Section(tr("background processes"))
    Body(tr("android 12 and newer stops linux programs when too many are running (\"phantom process killer\"). ") +
        tr("to switch that off: developer options → \"disable child process restrictions\", ") +
        tr("or on a pc:"), dim = true)
    Text(WelcomeStep.PHANTOM_ADB, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
    // FlowRow: auf schmalen Displays bricht der zweite Knopf um, statt abgeschnitten zu werden
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton(tr("copy command"), Palette.dim) {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("adb", WelcomeStep.PHANTOM_ADB))
            android.widget.Toast.makeText(context, tr("copied"), android.widget.Toast.LENGTH_SHORT).show()
        }
        OutlineButton(tr("developer options"), Palette.dim) {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                .onFailure { android.widget.Toast.makeText(context, tr("developer options are still off"), android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
}

@Composable
private fun LinuxStep(app: KittyApp, onDone: () -> Unit) {
    val context = LocalContext.current
    if (app.proot.installed) {
        State(true, tr("arch linux is already set up"), "")
        Spacer(Modifier.height(8.dp))
        Body(tr("change packages: settings → linux."), dim = true)
        return
    }
    Body(tr("arch linux arm, in proot. about 830 MB to download, 3 GB of free space, best on wi-fi."))
    Body(tr("next you choose root or your own user, and which packages to add. nothing is preselected."), dim = true)
    Spacer(Modifier.height(16.dp))
    OutlineButton(tr("set up now")) {
        onDone()
        context.startActivity(TerminalActivity.intent(context))
    }
    Spacer(Modifier.height(8.dp))
    Body(tr("or later: type \"terminal\" in the bar."), dim = true)
    if (app.termux.installed) Body(tr("you use termux? that works too: settings → termux."), dim = true)
}

@Composable private fun Body(text: String, dim: Boolean = false) {
    Text(text, color = if (dim) Palette.dim else Palette.foreground, fontFamily = Mono, fontSize = if (dim) 12.sp else 14.sp,
        modifier = Modifier.padding(bottom = 8.dp))
}

@Composable private fun Section(label: String) {
    Text(label, color = Palette.pink, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
}

@Composable private fun State(ok: Boolean, yes: String, no: String) {
    Text(if (ok) "✓ $yes" else "✗ $no", color = if (ok) Palette.lilac else Palette.hotPink, fontFamily = Mono, fontSize = 14.sp)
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
    Text("→ $label", color = Palette.cyan, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.clickable(onClick = go).padding(vertical = 6.dp))
}
