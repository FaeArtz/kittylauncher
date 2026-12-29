package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.linux.PackageGroup
import art.faeartz.kittylauncher.linux.Packages

/**
 * Die Paketliste zum Anhaken, für Setup und Einstellungen. [installed]: schon da (in den Einstellungen;
 * abhaken = entfernen). Was ein AUR-Helfer mitbringt, steht als "kommt mit" daneben.
 */
@Composable
fun PackagePicker(groups: List<PackageGroup>, selected: Set<String>, installed: Set<String> = emptySet(), onChange: (Set<String>) -> Unit) {
    // Nur was durch einen neu gewählten AUR-Helfer dazukommt und noch nicht da ist
    val pulled = Packages.pulledIn(selected - installed, groups) - installed - selected
    Column {
        for (g in groups) {
            Text(tr(g.title), color = Palette.pink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp))
            if (g.note.isNotEmpty()) Text(tr(g.note), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            for (p in g.packages) {
                val on = p.name in selected
                val auto = p.name in pulled
                Row(
                    Modifier.fillMaxWidth().clickable { onChange(if (on) selected - p.name else selected + p.name) }.padding(vertical = 6.dp),
                ) {
                    Text(
                        when { on -> "[x] "; auto -> "[+] "; else -> "[ ] " },
                        color = if (on || auto) Palette.pink else Palette.dim, fontFamily = Mono, fontSize = 14.sp,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = Palette.foreground, fontFamily = Mono, fontSize = 14.sp)
                        val extra = listOfNotNull(
                            p.description.takeIf { it.isNotEmpty() }?.let { tr(it) },
                            tr("from the AUR").takeIf { p.aur },
                            tr("comes along").takeIf { auto },
                            tr("installed").takeIf { p.name in installed && on },
                            tr("will be removed").takeIf { p.name in installed && !on },
                        ).joinToString(" · ")
                        if (extra.isNotEmpty()) Text(extra, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                    }
                    Text(tr("about {} MB", p.mb), color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
                }
            }
        }
    }
}
