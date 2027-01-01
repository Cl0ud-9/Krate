package dev.cl0ud9.krate.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import dev.cl0ud9.krate.ui.util.pressScale
import dev.cl0ud9.krate.ui.util.rememberDebouncedOnClick
import kotlinx.coroutines.delay

private const val APPEAR_STAGGER_MS = 60L
private const val APPEAR_RISE_PX = 48f

// how every tappable card and row on Home reacts: a slight shrink, a ripple rounded to its shape, double taps ignored
@Composable
internal fun Modifier.homeTappable(
    shape: Shape,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val debounced = rememberDebouncedOnClick(onClick = onClick)
    return pressScale(interactionSource)
        .clip(shape)
        .clickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = debounced)
}

// Home's cards rise into place one after another the first time it opens; coming back from another tab
// restores them already in place instead of replaying it
@Composable
internal fun HomeAppear(
    order: Int,
    content: @Composable () -> Unit,
) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!shown) {
            delay(order * APPEAR_STAGGER_MS)
            progress.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
            )
            shown = true
        }
    }
    Box(
        modifier =
            Modifier.graphicsLayer {
                alpha = progress.value.coerceIn(0f, 1f)
                translationY = (1f - progress.value) * APPEAR_RISE_PX
            },
    ) { content() }
}
