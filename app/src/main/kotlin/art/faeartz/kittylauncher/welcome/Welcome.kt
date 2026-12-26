package art.faeartz.kittylauncher.welcome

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
        Dots(step)
        Spacer(Modifier.height(24.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (step != WelcomeStep.Hello) {
                Text(step.title, color = Palette.lilac, fontFamily = Mono, fontSize = 24.sp)
                Spacer(Modifier.height(12.dp))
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
            step.previous?.let { p -> OutlineButton("zurück", Palette.dim) { step = p } }
            Spacer(Modifier.weight(1f))
            if (step.isLast) OutlineButton("fertig") { onDone() }
            else {
                if (step != WelcomeStep.Hello) Text("überspringen", color = Palette.dim, fontFamily = Mono, fontSize = 14.sp,
                    modifier = Modifier.clickable { step = step.next!! }.padding(8.dp))
                OutlineButton(if (step == WelcomeStep.Hello) "los" else "weiter") { step = step.next!! }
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
            val notify = Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val battery = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
            return SystemStatus(home, notify, battery)
        }
    }
}

@Composable
private fun Dots(step: WelcomeStep) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in WelcomeStep.entries) {
            Box(Modifier.size(if (s == step) 10.dp else 7.dp).clip(CircleShape)
                .background(if (s.ordinal <= step.ordinal) Palette.pink else Palette.surfaceHigh))
        }
    }
}

@Composable
private fun Hello() {
    Spacer(Modifier.height(32.dp))
    Text("kittylauncher", color = Palette.lilac, fontFamily = Mono, fontSize = 34.sp)
    Text(">_ hallo", color = Palette.pink, fontFamily = Mono, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(24.dp))
    Body("ein launcher mit einem echten arch linux drin, ohne root.")
    Body("unten die leiste: kurz tippen öffnet apps, ganze sätze gehen an einen agent.")
    Body("nach rechts wischen: widgets. hoch wischen: alle apps.")
    Spacer(Modifier.height(16.dp))
    Body("ein paar fragen, dann geht's los. alles lässt sich überspringen und später in den einstellungen ändern.", dim = true)
}

@Composable
private fun LauncherStep(status: SystemStatus, refresh: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    Body("damit die home-taste hierher führt, muss kittylauncher dein standard-launcher sein.")
    Spacer(Modifier.height(16.dp))
    State(status.isHome, "ist dein standard-launcher", "ist noch nicht dein standard-launcher")
    Spacer(Modifier.height(16.dp))
    if (!status.isHome) {
        OutlineButton("als standard festlegen") {
            val roles = context.getSystemService(RoleManager::class.java)
            // Nach zweimal Ablehnen zeigt Android den Dialog nicht mehr: dann die Systemseite
            val intent = roles?.takeIf { it.isRoleAvailable(RoleManager.ROLE_HOME) }?.createRequestRoleIntent(RoleManager.ROLE_HOME)
            runCatching { request.launch(intent ?: Intent(Settings.ACTION_HOME_SETTINGS)) }
                .onFailure { context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        }
        Spacer(Modifier.height(8.dp))
        Link("passiert nichts? systemseite öffnen") { context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
    }
}

@Composable
private fun LookStep(app: KittyApp) {
    val p = app.prefs
    Body("app-icons oder reine textliste im terminal-look?")
    Spacer(Modifier.height(8.dp))
    Choice("icons + text", null, p.showIcons) { p.chooseIcons(true) }
    Choice("nur text", null, !p.showIcons) { p.chooseIcons(false) }
    Spacer(Modifier.height(20.dp))
    Body("tastatur-layout für linux-apps:")
    Spacer(Modifier.height(8.dp))
    for ((id, label) in listOf("de" to "deutsch", "us" to "englisch (us)")) {
        Choice(label, null, p.layout == id) {
            p.chooseLayout(id)
            runCatching { Native.waylandLayout(id) }
        }
    }
}

@Composable
private fun AgentStep(app: KittyApp) {
    val p = app.prefs
    Body("welcher agent bekommt ganze sätze aus der leiste? installiert wird er erst beim ersten benutzen, nach einer rückfrage.")
    Spacer(Modifier.height(8.dp))
    for (a in Agent.entries) Choice(a.label, a.about, p.agent == a) { p.chooseAgent(a) }
    Choice("jedes mal fragen", "keiner als standard", p.agent == null) { p.chooseAgent(null) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsStep(status: SystemStatus, refresh: () -> Unit) {
    val context = LocalContext.current
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val askBattery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    Section("benachrichtigungen")
    Body("für \"linux läuft\" und wenn ein linux-fenster aus dem hintergrund aufgehen will.", dim = true)
    State(status.notifications, "erlaubt", "nicht erlaubt")
    if (!status.notifications && Build.VERSION.SDK_INT >= 33) {
        Spacer(Modifier.height(8.dp))
        OutlineButton("erlauben") { askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    }

    Section("akku")
    Body("ohne ausnahme beendet android linux im hintergrund nach einer weile.", dim = true)
    State(status.batteryFree, "keine einschränkung", "wird eingeschränkt")
    if (!status.batteryFree) {
        Spacer(Modifier.height(8.dp))
        OutlineButton("ausnahme erlauben") {
            @Suppress("BatteryLife")
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            runCatching { askBattery.launch(i) }.onFailure { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    // Den Phantom-Process-Killer gibt es erst ab Android 12
    if (Build.VERSION.SDK_INT < 31) return
    Section("hintergrund-prozesse")
    Body("android 12 und neuer beendet linux-programme, wenn zu viele laufen (\"phantom process killer\"). " +
        "abschalten: entwickleroptionen → \"einschränkungen für untergeordnete prozesse deaktivieren\", " +
        "oder am pc:", dim = true)
    Text(WelcomeStep.PHANTOM_ADB, color = Palette.foreground, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
    // FlowRow: auf schmalen Displays bricht der zweite Knopf um, statt abgeschnitten zu werden
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton("befehl kopieren", Palette.dim) {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("adb", WelcomeStep.PHANTOM_ADB))
            android.widget.Toast.makeText(context, "kopiert", android.widget.Toast.LENGTH_SHORT).show()
        }
        OutlineButton("entwickleroptionen", Palette.dim) {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                .onFailure { android.widget.Toast.makeText(context, "entwickleroptionen sind noch aus", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
}

@Composable
private fun LinuxStep(app: KittyApp, onDone: () -> Unit) {
    val context = LocalContext.current
    if (app.proot.installed) {
        State(true, "arch linux ist schon eingerichtet", "")
        Spacer(Modifier.height(8.dp))
        Body("pakete ändern: einstellungen → linux-pakete.", dim = true)
        return
    }
    Body("arch linux arm, unter proot. etwa 830 MB download, 3 GB frei nötig, am besten im wlan.")
    Body("du wählst gleich selbst: root oder eigener benutzer, und welche pakete dazukommen. nichts ist vorausgewählt.", dim = true)
    Spacer(Modifier.height(16.dp))
    OutlineButton("jetzt einrichten") {
        onDone()
        context.startActivity(TerminalActivity.intent(context))
    }
    Spacer(Modifier.height(8.dp))
    Body("oder später: in der leiste \"terminal\" tippen.", dim = true)
    if (app.termux.installed) Body("du nutzt termux? das geht zusätzlich: einstellungen → termux.", dim = true)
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
