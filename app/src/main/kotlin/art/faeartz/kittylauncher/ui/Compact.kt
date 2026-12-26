package art.faeartz.kittylauncher.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/** Niedrige Bildschirme: das Cover-Display der Flip-Handys (rund 340 dp) und Handys im Querformat. */
object Compact {
    private const val BELOW_DP = 480

    fun of(heightDp: Int) = heightDp < BELOW_DP

    @Composable fun now() = of(LocalConfiguration.current.screenHeightDp)

    /** Favoriten pro Reihe: außen lieber zwei Reihen mit größeren Zielen als sechs winzige nebeneinander. */
    fun perRow(count: Int, compact: Boolean) = if (compact && count > 4) (count + 1) / 2 else count.coerceAtLeast(1)
}
