package dev.ytkara.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ytkara.player.Floater
import kotlin.math.PI
import kotlin.math.sin

private const val MAX_OPACITY = 0.55f
private val RISE = 110.dp
private val SWAY = 9.dp

/**
 * The reaction emojis drifting up the screen. Half see-through at most, so lyrics behind them stay
 * readable, and never focusable.
 */
@Composable
fun FloatersOverlay(floaters: List<Floater>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        for (f in floaters) {
            key(f.id) {
                FloatingEmoji(
                    f,
                    // Centered on its start point.
                    Modifier.layout { measurable, c ->
                        val p = measurable.measure(c.copy(minWidth = 0, minHeight = 0))
                        layout(p.width, p.height) {
                            p.place((f.x * width).toInt() - p.width / 2, (f.y * height).toInt() - p.height / 2)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun FloatingEmoji(f: Floater, modifier: Modifier) {
    val visibleMs = (Floater.LIFETIME_MS - f.delayMs).toFloat()
    // Milliseconds since the emoji showed, after its delay.
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        t.animateTo(visibleMs, tween(durationMillis = visibleMs.toInt(), delayMillis = f.delayMs, easing = LinearEasing))
    }
    val density = LocalDensity.current
    val rise = with(density) { RISE.toPx() }
    val sway = with(density) { SWAY.toPx() }
    Text(
        f.emoji,
        fontSize = f.size.sp,
        modifier = modifier.graphicsLayer {
            val ms = t.value
            val progress = (ms / visibleMs).coerceIn(0f, 1f)
            alpha = when {
                ms <= 0f -> 0f
                ms < 300f -> MAX_OPACITY * ms / 300f
                ms > visibleMs - 900f -> MAX_OPACITY * ((visibleMs - ms) / 900f).coerceIn(0f, 1f)
                else -> MAX_OPACITY
            }
            val grow = FastOutSlowInEasing.transform((ms / 400f).coerceIn(0f, 1f))
            scaleX = 0.6f + 0.4f * grow
            scaleY = scaleX
            translationY = -rise * FastOutSlowInEasing.transform(progress)
            translationX = sway * sin(progress * 2 * PI).toFloat()
        },
    )
}
