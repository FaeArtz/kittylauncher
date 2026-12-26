package art.faeartz.kittylauncher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Die Farben des gewählten [Theme]s. Als Compose-Zustand: ein Wechsel zeichnet alles sofort neu. Die Namen
 * stammen aus finn-term (lilac, pink …) und meinen die Rolle, nicht den Farbton.
 */
object Palette {
    var theme by mutableStateOf(Themes.finnTerm)

    private fun c(rgb: Int) = Color(rgb or OPAQUE)
    val background get() = c(theme.background)
    val surface get() = c(theme.surface)
    val surfaceHigh get() = c(theme.surfaceHigh)
    val selection get() = c(theme.selection)
    val foreground get() = c(theme.foreground)
    val dim get() = c(theme.dim)
    val lilac get() = c(theme.accent)
    val violet get() = c(theme.accentDeep)
    val pink get() = c(theme.second)
    val hotPink get() = c(theme.alert)
    val cyan get() = c(theme.third)

    const val OPAQUE = 0xff000000.toInt()
}
