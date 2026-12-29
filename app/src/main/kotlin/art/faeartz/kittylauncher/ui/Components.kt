package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.apps.AppRepository
import art.faeartz.kittylauncher.apps.LaunchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val Mono = FontFamily.Monospace

/** Icon einer App, mit Punkt, wenn sie eine Benachrichtigung hat und das eingeschaltet ist. */
@Composable
fun AppIcon(item: LaunchItem, repo: AppRepository, size: Dp = 44.dp) {
    if (!art.faeartz.kittylauncher.apps.Dots.on(item)) { PlainAppIcon(item, repo, size); return }
    Box(Modifier.semantics { contentDescription = tr("new notification") }) {
        PlainAppIcon(item, repo, size)
        // Rand in Hintergrundfarbe, damit er sich von jedem Icon abhebt
        Box(Modifier.align(Alignment.TopEnd).offset(x = size / 14, y = -size / 14).size(size / 3.6f).background(Palette.background, CircleShape).padding(size / 26).background(Palette.pink, CircleShape))
    }
}

/** Im Hintergrund geladen; bis dahin (oder ohne Icon) der erste Buchstabe. */
@Composable
private fun PlainAppIcon(item: LaunchItem, repo: AppRepository, size: Dp) {
    if (Style.monoIcons) { MonoAppIcon(item, repo, size); return }
    // Schon geladen: ohne Umweg über einen Hintergrund-Thread, das zählt beim Scrollen
    val set = Style.iconSet
    val cached = remember(item.key, set) { repo.cachedIcon(item) }
    val icon = cached ?: produceState<ImageBitmap?>(null, item.key, set) { value = withContext(Dispatchers.IO) { repo.icon(item) } }.value
    // Icons aus einem Pack haben ihre eigene Form
    val shape = if (set.isEmpty() || icon == null) RoundedCornerShape(size / 4) else androidx.compose.ui.graphics.RectangleShape
    Box(Modifier.size(size).clip(shape), contentAlignment = Alignment.Center) {
        val bmp = icon
        if (bmp != null) {
            Image(bmp, contentDescription = null, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(Palette.surfaceHigh), contentAlignment = Alignment.Center) {
                Text(item.label.take(1).uppercase(), color = Palette.lilac, fontFamily = Mono, fontSize = (size.value * 0.45f).sp)
            }
        }
    }
}

/** Einfarbig in den Farben des Themes, auf einer Fläche im gewählten Look. */
@Composable
private fun MonoAppIcon(item: LaunchItem, repo: AppRepository, size: Dp) {
    val set = Style.iconSet
    val cached = remember(item.key, set) { repo.cachedMono(item) }
    val icon = cached ?: produceState<ImageBitmap?>(null, item.key, set) { value = withContext(Dispatchers.IO) { repo.monoIcon(item) } }.value
    Box(Modifier.size(size).frame(corner = size / 4), contentAlignment = Alignment.Center) {
        if (icon != null) Image(icon, contentDescription = null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Palette.lilac), modifier = Modifier.fillMaxSize(0.82f))
        else Text(item.label.take(1).uppercase(), color = Palette.lilac, fontFamily = Mono, fontSize = (size.value * 0.45f).sp)
    }
}

/** Kleiner Marker für Linux-Apps in gemischten Listen. */
@Composable
fun LinuxMark() {
    Text("linux", color = Palette.background, fontFamily = Mono, fontSize = 9.sp,
        modifier = Modifier.background(Palette.violet, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp))
}

@Composable
fun OutlineButton(label: String, color: Color = Palette.pink, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Text(label, color = color, fontFamily = Mono, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.border(1.dp, color, shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp))
}
