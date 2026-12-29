package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp

/** Eine Auswahl nebeneinander, für kurze Werte. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Chips(label: String, options: List<Pair<T, String>>, selected: T, pick: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.padding(bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, text) in options) {
                val on = value == selected
                Text(text, color = if (on) Palette.background else Palette.foreground, fontFamily = Mono, fontSize = 14.sp,
                    modifier = Modifier.semantics { this.selected = on }.background(if (on) Palette.pink else Palette.surface, RoundedCornerShape(8.dp))
                        .clickable { pick(value) }.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}

/** Regler für das eigene Theme. Alles färbt sich schon beim Ziehen um, gespeichert wird beim Loslassen. */
@Composable
fun ThemeMixer(app: KittyApp, saved: Recipe) {
    var r by remember(saved) { mutableStateOf(saved) }
    fun set(to: Recipe) { r = to; app.themes.mix(to, save = false) }
    val save = { app.themes.mix(r, save = true) }
    // Seite verlassen, während der Finger noch zieht: nichts Ungespeichertes stehen lassen
    val now by rememberUpdatedState(r)
    DisposableEffect(Unit) { onDispose { if (app.prefs.theme == Themes.OWN && now != app.prefs.ownTheme) app.themes.mix(now, save = true) } }
    val rainbow = remember { (0..360 step 30).map { Color(Themes.hsl(it % 360f, 0.8f, 0.65f) or Palette.OPAQUE) } }
    val main = r.first.toFloat()
    val gray = remember(r.first) { listOf(0f, 1f).map { Color(Themes.hsl(main, it, 0.65f) or Palette.OPAQUE) } }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).frame().padding(14.dp)) {
        Bar(tr("main color"), r.first, 359, rainbow, { set(r.copy(first = it)) }, save)
        Bar(tr("second color"), r.second, 359, rainbow, { set(r.copy(second = it)) }, save)
        Bar(tr("third color"), r.third, 359, rainbow, { set(r.copy(third = it)) }, save)
        Bar(tr("how colorful"), r.strength, 100, gray, { set(r.copy(strength = it)) }, save)
        Text(tr("text stays readable, whatever you pick."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Bar(label: String, value: Int, max: Int, colors: List<Color>, change: (Int) -> Unit, done: () -> Unit) {
    Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 13.sp)
    Slider(
        value = value.toFloat(), onValueChange = { change(it.toInt().coerceIn(0, max)) }, onValueChangeFinished = done, valueRange = 0f..max.toFloat(),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        thumb = { Box(Modifier.size(width = 12.dp, height = 28.dp).background(Palette.foreground, RoundedCornerShape(4.dp)).border(2.dp, Palette.background, RoundedCornerShape(4.dp))) },
        track = { Box(Modifier.fillMaxWidth().height(14.dp).background(Brush.horizontalGradient(colors), RoundedCornerShape(5.dp))) },
    )
}
