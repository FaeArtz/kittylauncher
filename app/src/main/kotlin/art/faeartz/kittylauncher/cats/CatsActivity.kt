package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import art.faeartz.kittylauncher.apps.appInfo
import art.faeartz.kittylauncher.apps.notificationPage
import art.faeartz.kittylauncher.apps.openAndroid
import java.time.ZoneId
import java.util.UUID

/** Alle Katzen, eine Katze (Verlauf, Zeiten, Gewicht, Tierarzt) und der Pixel-Editor. */
@OptIn(ExperimentalLayoutApi::class)
class CatsActivity : art.faeartz.kittylauncher.keys.KittyActivity() {
    private val cats get() = (application as KittyApp).cats
    private var open by mutableStateOf<String?>(null)
    private var painting by mutableStateOf(false)
    private val zone get() = ZoneId.systemDefault()

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) cats.update { it.copy(remind = true) }
        else if (!art.faeartz.kittylauncher.apps.PermissionAsk.refused(this, android.Manifest.permission.POST_NOTIFICATIONS)) Toast.makeText(this, tr("i can't remind you without the permission"), Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open = if (savedInstanceState != null) savedInstanceState.getString("open") else intent.getStringExtra(CAT)
        painting = savedInstanceState?.getBoolean("painting") ?: false
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        setContent { art.faeartz.kittylauncher.ui.KittyUi { Screen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open = intent.getStringExtra(CAT)
        painting = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("open", open)
        outState.putBoolean("painting", painting)
    }

    @Composable
    private fun Screen() {
        val s by cats.state.collectAsState()
        val cat = s.cats.firstOrNull { it.id == open }
        BackHandler(cat != null) { if (painting) painting = false else open = null }
        Box(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding()) {
            key(cat?.id, painting) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        cat == null -> Overview(s)
                        painting -> LookEditor(cat) { look -> cats.update { it.edit(cat.id) { c -> c.copy(look = look) } } }
                        else -> One(s, cat)
                    }
                }
            }
        }
    }

    // ---------- Übersicht ----------

    @Composable
    private fun Overview(s: CatsState) {
        val now = rememberNow(key = s)
        Title(tr("cats"))
        s.cats.forEachIndexed { i, c ->
            Row(Modifier.fillMaxWidth().clickable { open = c.id }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PixelCat(c.look, CatLogic.mood(s, c, now, zone), Modifier.size(80.dp, 64.dp), phase = i * 2)
                Spacer(Modifier.width(16.dp))
                Column {
                    Label(c.name, 16)
                    Hint(CatLogic.foodLine(s, c, now, zone))
                }
            }
        }
        OutlineButton(tr("+ cat")) {
            val id = UUID.randomUUID().toString()
            cats.update { it.copy(cats = it.cats + Cat(id, tr("cat {}", it.cats.size + 1), CatLook.PRESETS[it.cats.size % CatLook.PRESETS.size])) }
            open = id
        }

        Section(tr("litter box"))
        PlanEditor(s.litter) { p -> cats.update { it.copy(litter = p) } }
        if (s.litter.mode != Mode.OFF) {
            Hint(s.last(Care.LITTER, null)?.let { tr("last {}", CatLogic.ago(it.at, now)) } ?: tr("counts from the first entry"))
            OutlineButton(tr("litter cleaned")) { cats.log(Care.LITTER, listOf(null)) }
            History(s.entries.filter { it.kind == Care.LITTER })
        }

        Section(tr("reminders"))
        Check(s.remind, tr("remind me when something is due")) {
            when {
                s.remind -> cats.update { it.copy(remind = false) }
                Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                    art.faeartz.kittylauncher.apps.PermissionAsk.launch(askNotify, android.Manifest.permission.POST_NOTIFICATIONS)
                else -> cats.update { it.copy(remind = true) }
            }
        }
        if (s.remind) {
            // Aus einem Backup oder nachträglich abgeschaltet: der Haken allein erinnert dann an nichts
            var blocked by remember { mutableStateOf(false) }
            androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                blocked = !getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
                onPauseOrDispose {}
            }
            if (blocked) OutlineButton(tr("android blocks the reminders, tap to allow them")) { openAndroid(notificationPage(), appInfo()) }
            Hint(tr("quiet hours: whatever is due at night comes afterwards."))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("from {}", CatLogic.clock(s.quietFrom)), Palette.lilac) { pickTime(s.quietFrom) { m -> cats.update { it.copy(quietFrom = m) } } }
                OutlineButton(tr("to {}", CatLogic.clock(s.quietTo)), Palette.lilac) { pickTime(s.quietTo) { m -> cats.update { it.copy(quietTo = m) } } }
            }
        }

        Section(tr("share"))
        Sharing()
    }

    /** Gemeinsamer Stand über eine Datei in der Nextcloud. */
    @Composable
    private fun Sharing() {
        val share = cats.share
        val st by share.state.collectAsState()
        val a = st.account
        if (a == null) {
            var server by remember { mutableStateOf("") }
            Hint(tr("both phones show the same cats and who fed them. kittylauncher keeps a file in your nextcloud for that. reminders are set on each phone."))
            if (st.waiting) {
                Hint(tr("log in and allow access in the browser, then come back here."))
                OutlineButton(tr("cancel"), Palette.dim) { share.cancelLogin() }
            } else {
                Input(server, "cloud.example.com", KeyboardType.Uri) { server = it }
                OutlineButton(tr("connect to nextcloud")) {
                    share.login(server) { url -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                        .onFailure { Toast.makeText(this, tr("no browser found"), Toast.LENGTH_LONG).show() } }
                }
            }
        } else {
            Hint(tr("connected as {}, file: {}", a.name, CatShare.FILE))
            var who by remember { mutableStateOf("") }
            Hint(tr("the other person needs an account on the same nextcloud. share here first, then connect the other phone."))
            Input(who, tr("username"), KeyboardType.Text) { who = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (who.isNotBlank()) OutlineButton(tr("share with {}", who.trim())) { share.shareWith(who.trim()) }
                OutlineButton(tr("sync now"), Palette.lilac) { share.now() }
                OutlineButton(tr("disconnect"), Palette.dim) { share.disconnect() }
            }
        }
        st.message?.let { Hint(it) }
    }

    @Composable
    private fun Input(value: String, hint: String, type: KeyboardType, set: (String) -> Unit) {
        Box(Modifier.fillMaxWidth().border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(12.dp)) {
            if (value.isEmpty()) Text(hint, color = Palette.dim, fontFamily = Mono, fontSize = 14.sp)
            BasicTextField(value, set, singleLine = true, textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp),
                cursorBrush = SolidColor(Palette.pink), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = type), modifier = Modifier.fillMaxWidth())
        }
    }

    // ---------- eine Katze ----------

    @Composable
    private fun One(s: CatsState, cat: Cat) {
        val now = rememberNow(key = s)
        var weighing by remember { mutableStateOf(false) }
        var removing by remember { mutableStateOf(false) }
        fun edit(f: (Cat) -> Cat) = cats.update { it.edit(cat.id, f) }

        PixelCat(cat.look, CatLogic.mood(s, cat, now, zone), Modifier.fillMaxWidth().height(150.dp))
        var name by remember { mutableStateOf(cat.name) }
        Field(name, tr("name"), 22) { v ->
            name = v.take(24)
            if (name.isNotBlank()) edit { it.copy(name = name.trim()) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(tr("fed")) { cats.log(Care.FOOD, listOf(cat.id)) }
            OutlineButton(tr("medication"), Palette.cyan) { cats.log(Care.MEDS, listOf(cat.id)) }
            OutlineButton(tr("weigh"), Palette.lilac) { weighing = true }
            OutlineButton(tr("was at the vet"), Palette.lilac) { cats.log(Care.VET, listOf(cat.id)) }
            OutlineButton(tr("look"), Palette.lilac) { painting = true }
        }

        Section(tr("food"))
        PlanEditor(cat.food) { p -> edit { it.copy(food = p) } }
        Section(tr("medication"))
        PlanEditor(cat.meds) { p -> edit { it.copy(meds = p) } }
        if (cat.meds.mode == Mode.HOURS && s.last(Care.MEDS, cat.id) == null) Hint(tr("counts from the first entry"))

        Section(tr("vet"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(cat.vetAt?.let { tr("visit {}", CatLogic.date(it, zone)) } ?: tr("add a visit"), Palette.lilac) {
                pickDateTime(cat.vetAt ?: (now + 24 * 3_600_000L)) { t -> edit { it.copy(vetAt = t) } }
            }
            if (cat.vetAt != null) OutlineButton(tr("delete the visit"), Palette.dim) { edit { it.copy(vetAt = null) } }
        }
        Hint(tr("reminds you at 18:00 the day before, if reminders are on."))

        val weights = s.entries.filter { it.kind == Care.WEIGHT && it.cat == cat.id && it.value != null }.sortedBy { it.at }
        if (weights.isNotEmpty()) {
            Section(tr("weight"))
            Label(kg(weights.last().value!!) + (weights.getOrNull(weights.size - 2)?.let { " (${"%+.2f".format(java.util.Locale.ENGLISH, weights.last().value!! - it.value!!)})" } ?: ""), 16)
            if (weights.size > 1) WeightCurve(weights)
        }

        Section(tr("history"))
        History(s.entries.filter { it.cat == cat.id })
        Spacer(Modifier.height(12.dp))
        OutlineButton(tr("remove cat"), Palette.dim) { removing = true }

        if (weighing) Ask({ weighing = false }) {
            var text by remember { mutableStateOf("") }
            val value = text.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it < 40 }
            Label(tr("{} weighs (kg)", cat.name))
            Field(text, "4,2", 20, KeyboardType.Decimal) { text = it }
            OutlineButton(tr("save"), if (value != null) Palette.pink else Palette.dim) {
                if (value != null) { cats.log(Care.WEIGHT, listOf(cat.id), value); weighing = false }
            }
        }
        if (removing) Ask({ removing = false }) {
            Label(tr("remove {} and all entries?", cat.name))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("remove"), Palette.hotPink) { open = null; cats.update { it.without(cat.id) } }
                OutlineButton(tr("cancel"), Palette.dim) { removing = false }
            }
        }
    }

    @Composable
    private fun WeightCurve(weights: List<Entry>) {
        val values = weights.takeLast(30)
        Canvas(Modifier.fillMaxWidth().height(80.dp).padding(6.dp)) {
            val lo = values.minOf { it.value!! } - 0.1
            val hi = values.maxOf { it.value!! } + 0.1
            val t0 = values.first().at
            val span = (values.last().at - t0).coerceAtLeast(1)
            val points = values.map { Offset((it.at - t0).toFloat() / span * size.width, ((hi - it.value!!) / (hi - lo)).toFloat() * size.height) }
            val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
            drawPath(path, Palette.lilac, style = Stroke(2.dp.toPx()))
            points.forEach { drawCircle(Palette.pink, 3.dp.toPx(), it) }
        }
    }

    // ---------- Bausteine ----------

    /** Neueste zuerst; antippen = Zeit ändern oder löschen. */
    @Composable
    private fun History(entries: List<Entry>) {
        var limit by remember { mutableIntStateOf(8) }
        var picked by remember { mutableStateOf<Entry?>(null) }
        val sorted = entries.sortedByDescending { it.at }
        if (sorted.isEmpty()) Hint(tr("nothing here yet"))
        Column {
            sorted.take(limit).forEach { e ->
                Row(Modifier.fillMaxWidth().clickable { picked = e }.padding(vertical = 8.dp)) {
                    Text(CatLogic.date(e.at, zone), color = Palette.dim, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.width(120.dp))
                    Text(e.kind.done + (e.value?.let { " ${kg(it)}" } ?: "") + (e.by?.let { ", $it" } ?: ""), color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp)
                }
            }
        }
        if (sorted.size > limit) OutlineButton(tr("more"), Palette.dim) { limit += 30 }
        picked?.let { e ->
            Ask({ picked = null }) {
                Label("${e.kind.done}, ${CatLogic.date(e.at, zone)}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(tr("change time"), Palette.lilac) {
                        picked = null
                        pickDateTime(e.at) { t ->
                            val at = minOf(t, System.currentTimeMillis())
                            cats.update { s -> s.copy(entries = s.entries.map { if (it.id == e.id) it.copy(at = at) else it }) }
                        }
                    }
                    OutlineButton(tr("delete"), Palette.hotPink) { picked = null; cats.remove(listOf(e.id)) }
                }
            }
        }
    }

    @Composable
    private fun PlanEditor(plan: Plan, onPlan: (Plan) -> Unit) {
        val onChange = { p: Plan -> if (p != plan) onPlan(p.copy(since = System.currentTimeMillis())) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (m in Mode.entries) {
                Text(m.label, color = if (plan.mode == m) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp,
                    modifier = Modifier.clickable { onChange(plan.copy(mode = m)) }.padding(vertical = 8.dp))
            }
        }
        when (plan.mode) {
            Mode.OFF -> {}
            Mode.HOURS -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlineButton("−", Palette.lilac) { onChange(plan.copy(hours = (plan.hours - 1).coerceAtLeast(1))) }
                Label("${plan.hours} h")
                OutlineButton("+", Palette.lilac) { onChange(plan.copy(hours = (plan.hours + 1).coerceAtMost(24 * 30))) }
            }
            Mode.TIMES -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    plan.times.forEach { t ->
                        OutlineButton("${CatLogic.clock(t)} ×", Palette.lilac) { if (plan.times.size > 1) onChange(plan.copy(times = plan.times - t)) }
                    }
                    if (plan.times.size < 8) OutlineButton(tr("+ time")) { pickTime(12 * 60) { m -> onChange(plan.copy(times = (plan.times + m).distinct().sorted())) } }
                }
            }
        }
    }

    private fun pickTime(minutes: Int, onPick: (Int) -> Unit) {
        TimePickerDialog(this, DIALOG, { _, h, m -> onPick(h * 60 + m) }, minutes / 60, minutes % 60, true).show()
    }

    private fun pickDateTime(start: Long, onPick: (Long) -> Unit) {
        val z = Instant.ofEpochMilli(start).atZone(zone)
        DatePickerDialog(this, DIALOG, { _, y, mo, d ->
            pickTime(z.hour * 60 + z.minute) { m ->
                onPick(LocalDate.of(y, mo + 1, d).atTime(LocalTime.of(m / 60, m % 60)).atZone(zone).toInstant().toEpochMilli())
            }
        }, z.year, z.monthValue - 1, z.dayOfMonth).show()
    }

    private fun kg(v: Double) = "%.2f kg".format(java.util.Locale.ENGLISH, v)

    companion object {
        private const val CAT = "cat"
        private const val DIALOG = android.R.style.Theme_DeviceDefault_Dialog_Alert
        fun intent(context: Context, cat: String?): Intent = Intent(context, CatsActivity::class.java).putExtra(CAT, cat)
    }
}

@Composable
internal fun Title(text: String) = Text(text, color = Palette.lilac, fontFamily = Mono, fontSize = 22.sp)

@Composable
internal fun Section(text: String) = Text(text, color = Palette.lilac, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))

@Composable
internal fun Label(text: String, size: Int = 14) = Text(text, color = Palette.foreground, fontFamily = Mono, fontSize = size.sp)

@Composable
internal fun Hint(text: String) = Text(text, color = Palette.dim, fontFamily = Mono, fontSize = 12.sp)

@Composable
private fun Check(on: Boolean, label: String, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onTap).padding(vertical = 8.dp)) {
        Text(if (on) "[x] " else "[ ] ", color = if (on) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp)
        Label(label)
    }
}

@Composable
private fun Field(value: String, placeholder: String, size: Int, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Box {
            if (value.isEmpty()) Text(placeholder, color = Palette.dim, fontFamily = Mono, fontSize = size.sp)
            BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, cursorBrush = SolidColor(Palette.pink),
                textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = size.sp), keyboardOptions = KeyboardOptions(keyboardType = keyboard))
        }
        Spacer(Modifier.height(4.dp).fillMaxWidth())
        Spacer(Modifier.height(1.dp).fillMaxWidth().background(Palette.selection))
    }
}

@Composable
private fun Ask(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(8.dp)).border(1.dp, Palette.selection, RoundedCornerShape(8.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
        )
    }
}
