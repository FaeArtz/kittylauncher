package art.faeartz.kittylauncher.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Rahmen um das, was Tastatur oder Gamepad gerade ausgewählt haben; Berühren hellt kurz auf. */
private object FocusRing : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Ring(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 17

    private class Ring(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
        private var focused = 0
        private var pressed = 0
        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is FocusInteraction.Focus -> focused++
                        is FocusInteraction.Unfocus -> focused--
                        is PressInteraction.Press -> pressed++
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressed--
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            val corner = CornerRadius(6.dp.toPx())
            if (pressed > 0) drawRoundRect(Palette.lilac, cornerRadius = corner, alpha = 0.12f)
            if (focused > 0) drawRoundRect(Palette.pink, cornerRadius = corner, style = Stroke(2.dp.toPx()))
        }
    }
}

/** Hülle für jede Compose-Oberfläche des Launchers. */
@Composable
fun KittyUi(content: @Composable () -> Unit) = CompositionLocalProvider(LocalIndication provides FocusRing, content = content)
