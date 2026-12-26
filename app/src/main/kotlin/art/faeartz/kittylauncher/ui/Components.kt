package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.apps.AppRepository
import art.faeartz.kittylauncher.apps.LaunchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val Mono = FontFamily.Monospace

/** Icon einer App, im Hintergrund geladen; bis dahin (oder ohne Icon) der erste Buchstabe. */
@Composable
fun AppIcon(item: LaunchItem, repo: AppRepository, size: Dp = 44.dp) {
    // Schon geladen: ohne Umweg über einen Hintergrund-Thread, das zählt beim Scrollen
    val cached = remember(item.key) { repo.cachedIcon(item) }
    val icon = cached ?: produceState<ImageBitmap?>(null, item.key) { value = withContext(Dispatchers.IO) { repo.icon(item) } }.value
    val shape = RoundedCornerShape(size / 4)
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
