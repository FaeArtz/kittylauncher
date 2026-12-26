package art.faeartz.kittylauncher.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** App-Liste, die am Finger von unten hereinkommt. [progress]: 0 = zu, 1 = ganz offen. */
class Sheet(private val scope: CoroutineScope, private val density: Float) {
    var progress by mutableFloatStateOf(0f); private set
    /** Wohin sie will; bleibt während des Ziehens beim alten Stand. */
    var open by mutableStateOf(false); private set
    /** Höhe in Pixeln, setzt das Layout. */
    var height = 1f
    private var job: Job? = null

    /** Fingerbewegung in Pixeln (nach unten positiv); gibt zurück, wie viel davon gebraucht wurde. */
    fun drag(dy: Float): Float {
        job?.cancel()
        val old = progress
        progress = (old - dy / height).coerceIn(0f, 1f)
        return (old - progress) * height
    }

    /** Losgelassen: je nach Schwung und Weg auf oder zu. */
    fun settle(velocity: Float) = go(target(progress, velocity / density, open), velocity)

    fun go(open: Boolean, velocity: Float = 0f) {
        this.open = open
        job?.cancel()
        job = scope.launch {
            animate(progress, if (open) 1f else 0f, -velocity / height, spring(Spring.DampingRatioNoBouncy, 700f, 0.0005f)) { v, _ -> progress = v.coerceIn(0f, 1f) }
        }
    }

    /** Ohne Animation, wenn es keiner sieht. */
    fun snap(open: Boolean) { job?.cancel(); this.open = open; progress = if (open) 1f else 0f }

    /** Die Liste darin scrollt zuerst; erst ganz oben zieht der Finger die Liste selbst nach unten. */
    val nested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (source == NestedScrollSource.UserInput && progress < 1f && available.y < 0) Offset(0f, drag(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (source == NestedScrollSource.UserInput && available.y > 0) Offset(0f, drag(available.y)) else Offset.Zero

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (progress >= 1f || progress <= 0f && !open) return Velocity.Zero
            settle(available.y)
            return available
        }
    }

    companion object {
        /** Ab diesem Tempo (dp/s) zählt nur die Richtung. */
        private const val FLICK = 300f

        fun target(progress: Float, dpPerSecond: Float, wasOpen: Boolean): Boolean = when {
            dpPerSecond < -FLICK -> true
            dpPerSecond > FLICK -> false
            else -> progress > if (wasOpen) 0.8f else 0.2f
        }
    }
}

/**
 * Fertig aufgebaut, aber nur platziert, wenn sichtbar: dann kostet das Hereinziehen nur Verschieben, und versteckt
 * findet weder Finger noch Tastatur noch Vorlesefunktion etwas darin.
 */
fun Modifier.stage(visible: () -> Boolean, layer: GraphicsLayerScope.() -> Unit): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    layout(p.width, p.height) { if (visible()) p.placeWithLayer(0, 0, layerBlock = layer) }
}
