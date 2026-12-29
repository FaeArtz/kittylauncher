package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import art.faeartz.kittylauncher.ui.Tile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/** Ein Widget einer anderen App. Es malt sich selbst, darum ohne unseren Rahmen. */
@Composable
fun AndroidWidgetTile(app: KittyApp, p: Placement, onHold: () -> Unit) {
    val context = LocalContext.current
    val hold by rememberUpdatedState(onHold)
    val widgets = app.androidWidgets
    key(p.instance, widgets.changes) {
        val view = remember { widgets.view(context, p.instance) }
        if (view != null) BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = maxWidth.value
            val h = maxHeight.value
            AndroidView(factory = { view.apply { this.onHold = { hold() }; setPadding(0, 0, 0, 0) } }, Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)), update = { it.fit(w, h) })
        } else {
            // Aus einer Sicherung: die Nummer von früher gilt hier nicht. Sonst wurde die App entfernt.
            val fresh = widgets.id(p.instance) == null
            Tile("widget", Modifier.fillMaxSize().pointerInput(p) { detectTapGestures(onLongPress = { hold() }) { context.activity()?.let { widgets.forget(p.instance); widgets.again(it, p) } } }) {
                Text(if (fresh) tr("tap to set this widget up again") else tr("its app is gone or changed\ntap to try again"), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            }
        }
    }
}

/** Im Regal: was die Apps auf dem Handy an Widgets mitbringen. */
@Composable
internal fun AndroidWidgetList(app: KittyApp, query: String, modifier: Modifier, pick: (AndroidWidgets.Entry) -> Unit) {
    val density = LocalDensity.current
    val cell = with(density) { (minOf(LocalConfiguration.current.screenWidthDp, LocalConfiguration.current.screenHeightDp) / GRID_COLS).dp.toPx() }
    val all by produceState<List<AndroidWidgets.Entry>?>(null) { value = withContext(Dispatchers.IO) { app.androidWidgets.entries(cell) } }
    val shown = remember(all, query) { all?.filter { e -> query.isBlank() || listOf(e.app, e.label).any { it.contains(query.trim(), ignoreCase = true) } } }
    LazyColumn(modifier) {
        item { Text(tr("they belong to their apps, so they look and act the way the app wants."), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        if (shown == null) item { Text("…", color = Palette.dim, fontFamily = Mono) }
        else if (shown.isEmpty()) item { Text(tr("nothing found"), color = Palette.dim, fontFamily = Mono, fontSize = 13.sp) }
        else for ((name, list) in shown.groupBy { it.app }) {
            item(key = "h:$name") { Text(name.lowercase(), color = Palette.pink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) }
            items(list, key = { "${it.info.provider.flattenToString()}@${it.info.profile.hashCode()}" }) { e ->
                Row(Modifier.fillMaxWidth().clickable { pick(e) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val context = LocalContext.current
                    val picture by produceState<ImageBitmap?>(null, e) { value = withContext(Dispatchers.IO) { preview(context, e) } }
                    Box(Modifier.size(104.dp, 72.dp), contentAlignment = Alignment.Center) { picture?.let { Image(it, null, Modifier.fillMaxSize()) } }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(e.label, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${e.w}×${e.h}" + (e.about?.let { " · $it" } ?: ""), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Vorschaubild der App, sonst ihr Icon; klein gerechnet, manche bringen riesige mit. */
private fun preview(context: Context, e: AndroidWidgets.Entry): ImageBitmap? = runCatching {
    val d = e.info.loadPreviewImage(context, 0) ?: e.info.loadIcon(context, 0) ?: return null
    val max = 104 * context.resources.displayMetrics.density
    val k = minOf(1f, max / maxOf(d.intrinsicWidth, d.intrinsicHeight, 1))
    d.toBitmap((d.intrinsicWidth * k).toInt().coerceAtLeast(1), (d.intrinsicHeight * k).toInt().coerceAtLeast(1)).asImageBitmap()
}.getOrNull()
