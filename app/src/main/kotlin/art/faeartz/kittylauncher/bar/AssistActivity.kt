package art.faeartz.kittylauncher.bar

import art.faeartz.kittylauncher.ui.tr
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import art.faeartz.kittylauncher.HomeActivity
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.apps.LaunchItem
import art.faeartz.kittylauncher.apps.Route
import art.faeartz.kittylauncher.apps.route
import art.faeartz.kittylauncher.keys.KittyActivity
import art.faeartz.kittylauncher.matchApps
import art.faeartz.kittylauncher.ui.KittyUi
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.voice.Voice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Die Leiste über der App, die gerade offen ist: Android ruft sie, wenn kittylauncher als Assistent gewählt ist
 * (Power-Taste halten). Liest nichts vom Bildschirm darunter und zeigt sich nicht über der Bildschirmsperre.
 */
class AssistActivity : KittyActivity() {
    private val app get() = application as KittyApp
    /** Zählt Aufrufe: noch einmal halten, während die Leiste offen ist, heißt sprechen. */
    private var calls by mutableIntStateOf(0)
    private var micGranted: (() -> Unit)? = null
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) micGranted?.invoke() else if (!art.faeartz.kittylauncher.apps.PermissionAsk.refused(this, android.Manifest.permission.RECORD_AUDIO)) toast(tr("microphone permission missing: app info → permissions"))
        micGranted = null
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

    private fun withMic(go: () -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) go()
        else { micGranted = go; art.faeartz.kittylauncher.apps.PermissionAsk.launch(askMic, android.Manifest.permission.RECORD_AUDIO) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        calls++
    }

    override fun onStop() {
        app.voice.cancel()
        super.onStop()
        // Nie im Hintergrund liegen bleiben; nur gedreht heißt nicht weg
        if (!isChangingConfigurations) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        setContent { KittyUi { Assist() } }
    }

    @Composable
    private fun Assist() {
        val prefs = app.prefs
        val repo = app.apps
        val voice = app.voice
        val focus = LocalFocusManager.current
        val field = remember { FocusRequester() }
        var items by remember { mutableStateOf(repo.lastItems) }
        LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { repo.items() } }
        var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var choosing by remember { mutableStateOf<String?>(null) }
        var installing by remember { mutableStateOf<Pair<Agent, String>?>(null) }
        val matches = remember(items, query) { if (query.isBlank()) emptyList() else matchApps(items, query) }

        fun open(item: LaunchItem) {
            if (item is LaunchItem.LinuxApp) {
                app.openOnHome = item
                startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else repo.launch(this, item)
            finish()
        }
        fun ask(text: String) {
            val agent = prefs.agent
            if (agent == null) { choosing = text; return }
            if (prefs.agentBackend == "arch" && !repo.agentInstalled(agent)) { installing = agent to text; return }
            repo.ask(this, agent, text)
            finish()
        }
        fun submit(text: String) {
            when (val r = route(text, if (text.isBlank()) emptyList() else matchApps(items, text))) {
                is Route.Open -> open(r.item)
                is Route.Ask -> ask(r.text)
                is Route.Copy -> { copyAnswer(this, r.text); finish() }
                is Route.Termux -> { repo.runInTermux(this, r.command); finish() }
                Route.Nothing -> {}
            }
        }
        val submitNow by rememberUpdatedState(::submit)
        fun speak() {
            if (voice.state != Voice.State.Idle) { voice.stop(); return }
            focus.clearFocus()
            withMic { voice.start { said -> if (prefs.voiceSend && route(said, emptyList()) !is Route.Termux) submitNow(said) else query = said } }
        }
        LaunchedEffect(calls) {
            if (calls > 0 || prefs.assistListens && query.isEmpty()) speak()
            else runCatching { field.requestFocus() }
        }
        voice.error?.let { why -> LaunchedEffect(why) { toast(why); voice.clearError() } }

        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).pointerInput(Unit) { detectTapGestures { finish() } }) {
            Column(
                Modifier.align(Alignment.BottomCenter).systemBarsPadding().displayCutoutPadding().imePadding().padding(10.dp).widthIn(max = 640.dp)
                    .background(Palette.background, RoundedCornerShape(16.dp)).padding(10.dp)
                    // Daneben schließt, hier drin nicht
                    .pointerInput(Unit) { detectTapGestures {} },
            ) {
                if (query.isNotBlank()) Results(app, emptyMap(), matches, query, prefs.showIcons, prefs.agent, ::open, {}, ::ask, Modifier.fillMaxWidth().heightIn(max = 320.dp).padding(horizontal = 6.dp)) { copyAnswer(this@AssistActivity, it); finish() }
                if (voice.state != Voice.State.Idle) ListeningBar(voice, ::speak)
                else Bar(app, query, onQuery = { query = it }, agent = prefs.agent, onEnter = { if (!isFinishing) submit(query) },
                    onAgent = { choosing = "" }, onMic = ::speak, focusRequester = field)
            }
        }
        choosing?.let { text -> AgentChooser(prefs.agent, repo::agentInstalled, onDismiss = { choosing = null }) { agent ->
            prefs.chooseAgent(agent)
            choosing = null
            if (text.isNotBlank()) ask(text)
        } }
        installing?.let { (agent, text) -> InstallAgent(agent, onDismiss = { installing = null }) { repo.ask(this, agent, text); finish() } }
    }

    companion object {
        fun chosen(context: Context): Boolean = runCatching {
            context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
        }.getOrDefault(false)

        /** Wählen kann nur der Mensch, in Androids Einstellungen; nicht jedes Handy kennt die direkte Seite. */
        fun openChoice(context: Context) {
            for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS))
                if (runCatching { context.startActivity(Intent(action)) }.isSuccess) return
        }
    }
}
