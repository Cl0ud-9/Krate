package dev.cl0ud9.krate.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.kyant.backdrop.backdrops.LayerBackdrop
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.ui.components.HeaderButtonColors
import dev.cl0ud9.krate.ui.components.HeaderIconButton
import dev.cl0ud9.krate.ui.util.ScrollClaim
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// a detail page's heading lives below the back button and rides up with the content as the user
// scrolls, instead of sitting fixed in a conventional toolbar - the min/max bounds and the snap
// halfway through are the same shape as the app's other scrollable sections, just without a subtitle
private val HeaderMinHeight = 64.dp

// how far the header's glass reaches past the screen's sides and top, and its corners, so its bent edges stay off
// screen except along the bottom
private val GlassBleed = 40.dp
private val MIN_TITLE_SIZE = 12.sp
private val BleedShape = RoundedCornerShape(32.dp)
private val HeaderMaxHeight = 128.dp

// breathing room between the header and whatever the screen's first card/row is - without it, the
// header's surfaceContainerHigh sits directly against a card's surfaceContainer with no gap, and
// the two tones are close enough to read as a rendering mistake rather than a deliberate layering
val DetailContentTopGap = 12.dp
private const val EXPANDED_TITLE_SCALE = 1.15f
private const val COLLAPSED_TITLE_SCALE = 0.9f
private val ExpandedTitleStartPadding = 20.dp
private val CollapsedTitleStartPadding = 64.dp
private val TitleEndPadding = 24.dp

// the title sits in a fixed-height box, vertically centered on a Y position that's lerped between
// two exact targets rather than a generic top/bottom alignment bias - expanded, that position sits
// near the header's bottom edge, clear of the back button above it; collapsed, it's pinned to the
// back button's own vertical center (below) so the two align exactly instead of only approximately
private val TitleContainerHeight = 64.dp
internal val BackButtonTopPadding = 4.dp
internal val BackButtonSize = 40.dp
private val CollapsedTitleCenterY = BackButtonTopPadding + BackButtonSize / 2
private val ExpandedTitleCenterY = HeaderMaxHeight - TitleContainerHeight / 2
private val TitleTransformOrigin = TransformOrigin(0f, 0.5f)

// a detail header's live collapse state - height tracks the user's drag directly (not a fixed-time
// animation) so it always matches finger position, and only snaps to an edge once the drag ends
class CollapsingHeaderState internal constructor(
    private val heightPx: Animatable<Float, *>,
    internal val minHeightPx: Float,
    internal val maxHeightPx: Float,
    private val density: Density,
) {
    // the header fully open: what a page pads its top by, the page itself moving up as the header shrinks
    val expandedHeight: Dp
        get() = with(density) { maxHeightPx.toDp() }

    val collapseFraction: Float
        get() = (1f - (heightPx.value - minHeightPx) / (maxHeightPx - minHeightPx)).coerceIn(0f, 1f)

    internal val currentPx: Float get() = heightPx.value

    internal suspend fun snapTo(value: Float) = heightPx.snapTo(value.coerceIn(minHeightPx, maxHeightPx))

    internal suspend fun animateTo(value: Float) =
        heightPx.animateTo(
            value.coerceIn(minHeightPx, maxHeightPx),
            spring(stiffness = Spring.StiffnessMedium),
        )
}

// mirrors the drag-to-collapse behavior used for the app's other scrollable headers: scrolling the
// content first shrinks the header (consuming the drag itself) and only once it bottoms out does the
// content underneath actually start moving, so the transition tracks the finger instead of a canned
// animation. Reading scrollState directly (not a LazyListState) since every detail page here is a
// plain Column, not a list
@Composable
fun rememberCollapsingHeaderState(scrollState: ScrollState): CollapsingHeaderState {
    val density = LocalDensity.current
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val minHeightPx = with(density) { (HeaderMinHeight + statusBarInset).toPx() }
    val maxHeightPx = with(density) { (HeaderMaxHeight + statusBarInset).toPx() }
    val heightPx = remember { Animatable(maxHeightPx) }
    val state =
        remember(minHeightPx, maxHeightPx) { CollapsingHeaderState(heightPx, minHeightPx, maxHeightPx, density) }
    val scope = rememberCoroutineScope()

    // once the drag ends, settle fully open or fully closed - reopening only if the content is
    // still scrolled to its very top, matching how a mid-list release should stay collapsed
    LaunchedEffect(scrollState.isScrollInProgress) {
        if (scrollState.isScrollInProgress) return@LaunchedEffect
        val midpoint = (minHeightPx + maxHeightPx) / 2f
        val target = if (state.currentPx > midpoint && scrollState.value == 0) maxHeightPx else minHeightPx
        if (state.currentPx != target) scope.launch { state.animateTo(target) }
    }

    return state
}

// intercepts scroll before the content's own ScrollState sees it: shrinks/grows the header by the
// drag delta first, and only lets the remainder reach the content once the header has hit a bound -
// so a fast fling still lands smoothly instead of the header and the list both jumping at once
@Composable
fun collapsingHeaderNestedScrollConnection(
    state: CollapsingHeaderState,
    scrollState: ScrollState,
    claim: ScrollClaim? = null,
): NestedScrollConnection {
    val scope = rememberCoroutineScope()
    return remember(state, scrollState, claim) {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val delta = available.y
                val isScrollingDown = delta < 0
                // a drag a box inside the page has claimed scrolls only that box
                if (claim?.claimed == true || (!isScrollingDown && scrollState.value > 0)) return Offset.Zero

                val previous = state.currentPx
                val target = (previous + delta).coerceIn(state.minHeightPx, state.maxHeightPx)
                val consumed = target - previous
                if (consumed.roundToInt() != 0) {
                    scope.launch { state.snapTo(target) }
                }
                val canConsume = !(isScrollingDown && target == state.minHeightPx)
                return if (canConsume) Offset(0f, consumed) else Offset.Zero
            }
        }
    }
}

// back button pinned top-start the whole time; the title itself slides from a large left-aligned
// line near the bottom of the expanded header up to a small line beside the button once collapsed,
// with the bar's own background fading in over the same stretch instead of staying always-opaque
@Suppress("LongParameterList")
@Composable
fun CollapsingDetailHeader(
    title: String,
    state: CollapsingHeaderState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    glass: LayerBackdrop? = null,
    // one button at the top right, level with Back, for what the page offers (Share on an app's page)
    action: (@Composable BoxScope.() -> Unit)? = null,
) {
    // how far it has collapsed changes on every frame of a scroll, so it's only ever read while measuring and
    // drawing: the header moves without being composed again
    val solidAlpha = { (state.collapseFraction * 2f).coerceIn(0f, 1f) }
    val solidShowing by remember(state) { derivedStateOf { state.collapseFraction > 0f } }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val height = state.currentPx.roundToInt()
                    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                    layout(placeable.width, height) { placeable.place(0, 0) }
                }.zIndex(1f)
                // the header owns its own area: a tap on it never reaches the page scrolled underneath
                .pointerInput(Unit) {},
    ) {
        // nothing behind the title while open; collapsing fades in the bar, solid or glass. Glass is always there,
        // frosting only the page's own background until content slides under it, so it never pops in
        if (glass != null || solidShowing) HeaderSurface(glass = glass, alpha = solidAlpha)
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(SideInsets)) {
            HeaderTitle(title = title, fraction = { state.collapseFraction })
            HeaderIconButton(
                onClick = onBack,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 12.dp, top = BackButtonTopPadding)
                        .size(BackButtonSize),
                colors =
                    HeaderButtonColors(
                        MaterialTheme.colorScheme.surfaceContainerLow,
                        MaterialTheme.colorScheme.onSurface,
                    ),
            ) {
                Icon(painterResource(R.drawable.ic_arrow_back_rounded), contentDescription = "Back")
            }
            action?.invoke(this)
        }
    }
}

@Composable
private fun BoxScope.HeaderSurface(
    glass: LayerBackdrop?,
    alpha: () -> Float,
) {
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier =
            Modifier
                .matchParentSize()
                .then(
                    if (glass == null) {
                        Modifier.graphicsLayer { this.alpha = alpha() }.background(color)
                    } else {
                        // drawn wider and taller than the header so the glass's bent sides fall off screen: only the
                        // bottom edge, where content slides under, bends light like the navigation bar does
                        Modifier
                            .bleed(GlassBleed)
                            .liquidGlass(
                                glass,
                                BleedShape,
                                GlassEdge.ALL,
                                strength = alpha,
                                header = true,
                                look = GlassLook.Floating,
                            )
                    },
                ),
    )
}

// a page padded for the header fully open, moved up by however much the header has shrunk. Done while placing, so a
// collapsing header moves the page without composing it again on every frame
internal fun Modifier.followsHeader(state: CollapsingHeaderState): Modifier =
    layout { measurable, constraints ->
        val shift = (state.maxHeightPx - state.currentPx).roundToInt().coerceAtLeast(0)
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else null
        val placeable =
            measurable.measure(
                if (height == null) constraints else Constraints.fixed(constraints.maxWidth, height + shift),
            )
        layout(placeable.width, height ?: placeable.height) { placeable.place(0, -shift) }
    }

// lays the piece out larger by [amount] on the sides and top, centred on where it was, without moving anything else
private fun Modifier.bleed(amount: Dp): Modifier =
    layout { measurable, constraints ->
        val extra = amount.roundToPx()
        val placeable =
            measurable.measure(
                Constraints.fixed(constraints.maxWidth + extra * 2, constraints.maxHeight + extra),
            )
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-extra, -extra) }
    }

// vertically centered on centerY via a fixed-height box + offset, rather than top/bottom alignment,
// so it lands on an exact pixel target (the back button's own center once collapsed) at any fraction
@Composable
private fun BoxScope.HeaderTitle(
    title: String,
    fraction: () -> Float,
) {
    val scale = { lerp(EXPANDED_TITLE_SCALE, COLLAPSED_TITLE_SCALE, fraction()) }
    Box(
        modifier =
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .height(TitleContainerHeight)
                .offset {
                    val centerY = lerp(ExpandedTitleCenterY, CollapsedTitleCenterY, fraction())
                    IntOffset(0, (centerY - TitleContainerHeight / 2).roundToPx())
                },
        contentAlignment = Alignment.CenterStart,
    ) {
        // a long title at a big text size shrinks to fit its line rather than being cut off
        val style =
            MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        BasicText(
            text = title,
            style = style,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = MIN_TITLE_SIZE, maxFontSize = style.fontSize),
            // the title is drawn larger than it's laid out while the header is open, so it's fitted to the line's
            // width divided by that, and the enlarged title ends at the edge instead of past it
            modifier =
                Modifier
                    .layout { measurable, constraints ->
                        val start =
                            lerp(ExpandedTitleStartPadding, CollapsedTitleStartPadding, fraction()).roundToPx()
                        val line = (constraints.maxWidth - start - TitleEndPadding.roundToPx()).coerceAtLeast(0)
                        val width = (line / maxOf(scale(), 1f)).roundToInt()
                        val placeable =
                            measurable.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0))
                        layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(start, 0) }
                    }.graphicsLayer {
                        scaleX = scale()
                        scaleY = scale()
                        transformOrigin = TitleTransformOrigin
                    },
        )
    }
}
