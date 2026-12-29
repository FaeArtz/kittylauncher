package art.faeartz.kittylauncher.icons

import art.faeartz.kittylauncher.ui.tr
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.apps.LaunchItem
import art.faeartz.kittylauncher.ui.AppIcon
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ein paar Apps, wie sie gerade aussehen. */
@Composable
fun IconPreview(app: KittyApp) {
    val some = remember { app.apps.lastItems.let { l -> l.filter { it.key in app.prefs.favorites }.ifEmpty { l }.take(6) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in some) AppIcon(i, app.apps, 42.dp) }
}

/** Auswahl des Icon-Packs. [seen] zählt hoch, wenn die Seite wieder zu sehen ist: vielleicht wurde eins installiert. */
@Composable
fun IconPackSection(app: KittyApp, seen: Int, choice: @Composable (String, String?, Boolean, () -> Unit) -> Unit, link: @Composable (String, () -> Unit) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var packs by remember { mutableStateOf<List<IconPacks.Found>?>(null) }
    val about = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(seen) {
        withContext(Dispatchers.IO) {
            app.apps.refreshIcons()
            val found = IconPacks.installed(context).also { packs = it }
            val apps = app.apps.lastItems.filterIsInstance<LaunchItem.AndroidApp>().map { it.packageName }.distinct()
            for (p in found) {
                val f = IconPack.open(context, p.id)?.filter
                about[p.id] = if (f == null) tr("nothing usable in it") else tr("knows {} of your {} apps", apps.count(f::covers), apps.size)
            }
        }
    }
    fun choose(id: String?) { app.prefs.chooseIconPack(id); scope.launch(Dispatchers.IO) { app.apps.refreshIcons() } }
    val now = app.prefs.iconPack
    choice(tr("no pack"), tr("the icons your apps come with"), now == null) { choose(null) }
    for (s in PixelStyle.entries) choice(tr(s.label), tr(s.about), now == s.id) { choose(s.id) }
    IconStoreSection(app, ::choose, choice, link)
    packs?.let { list ->
        for (p in list) choice(p.label, about[p.id] ?: "…", now == p.id) { choose(p.id) }
        if (now != null && PixelStyle.of(now) == null && !now.startsWith(IconStore.PREFIX) && list.none { it.id == now }) choice(now, tr("not installed right now"), true) {}
        if (list.isEmpty()) Text(tr("no icon pack installed yet. packs made for nova, adw or lawnchair work here too."), color = Palette.dim, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        link(tr("look for icon packs on f-droid")) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://search.f-droid.org/?q=icon+pack"))) }
        }
    }
}
