package art.faeartz.kittylauncher

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.terminal.TerminalActivity
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class HomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Home(loadApps = ::launchableApps, launch = ::launch) }
    }

    private fun launchableApps(): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = if (android.os.Build.VERSION.SDK_INT >= 33) {
            packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") packageManager.queryIntentActivities(intent, 0)
        }
        return found
            .filter { it.activityInfo.packageName != packageName }
            .map { AppEntry(it.loadLabel(packageManager).toString(), it.activityInfo.packageName, it.activityInfo.name) } +
            AppEntry("Terminal", packageName, TerminalActivity::class.java.name)
    }

    private fun launch(app: AppEntry) {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activity))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { startActivity(intent) }
    }
}

private val mono = FontFamily.Monospace

@Composable
private fun Home(loadApps: () -> List<AppEntry>, launch: (AppEntry) -> Unit) {
    var apps by remember { mutableStateOf(emptyList<AppEntry>()) }
    var query by remember { mutableStateOf("") }
    var drawerOpen by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { apps = loadApps() }

    fun close() { query = ""; drawerOpen = false; focus.clearFocus() }
    BackHandler(enabled = drawerOpen) { close() }

    val shown = remember(apps, query) { matchApps(apps, query) }

    Column(
        Modifier.fillMaxSize().background(Palette.background).systemBarsPadding().imePadding().padding(16.dp)
    ) {
        if (drawerOpen) {
            LazyColumn(Modifier.weight(1f), reverseLayout = true) {
                items(shown, key = { it.packageName + "/" + it.activity }) { app ->
                    Text(
                        app.label,
                        color = if (app == shown.firstOrNull()) Palette.pink else Palette.foreground,
                        fontFamily = mono, fontSize = 18.sp,
                        modifier = Modifier.fillMaxWidth().clickable { launch(app); close() }.padding(vertical = 10.dp),
                    )
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
            Clock()
            Spacer(Modifier.weight(1f))
            Text(Native.versionLine(), color = Palette.dim, fontFamily = mono, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
        }
        Bar(query, onQuery = { query = it }, onFocus = { if (it) drawerOpen = true },
            onEnter = { shown.firstOrNull()?.let { launch(it); close() } })
    }
}

@Composable
private fun Clock() {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(1_000) } }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), color = Palette.lilac, fontFamily = mono, fontSize = 72.sp)
        Text(now.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM")), color = Palette.pink, fontFamily = mono, fontSize = 16.sp)
    }
}

@Composable
private fun Bar(query: String, onQuery: (String) -> Unit, onFocus: (Boolean) -> Unit, onEnter: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().background(Palette.surface, shape).border(1.dp, Palette.selection, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("❯ ", color = Palette.pink, fontFamily = mono, fontSize = 16.sp)
        BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            textStyle = TextStyle(color = Palette.foreground, fontFamily = mono, fontSize = 16.sp),
            cursorBrush = SolidColor(Palette.pink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onEnter() }),
            modifier = Modifier.weight(1f).onFocusChanged { onFocus(it.isFocused) },
            decorationBox = { inner ->
                if (query.isEmpty()) Text("apps oder frage…", color = Palette.dim, fontFamily = mono, fontSize = 16.sp)
                inner()
            },
        )
    }
}
