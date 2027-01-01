package dev.cl0ud9.krate.ui.details

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.ui.components.SwapMotion
import kotlin.math.roundToInt

private const val FOLD_MS = 320
private const val ENTER_MS = 220
private const val ENTER_DELAY_MS = 60
private const val EXIT_MS = 100

// a card starting above this is under the page's header, out of sight
private val HEADER_EDGE = 120.dp

// whether the notes are open, and the page's scroll, which travels with them as they close
internal data class NotesFold(
    val expanded: Boolean,
    val scroll: ScrollState,
)

// the notes themselves, folding between the preview and the whole. One value drives the height and, when the card's
// start has scrolled away, the page with it, so the two move as one
@Composable
internal fun FoldingNotes(
    app: AppProfile,
    builds: List<ArtifactInfo>,
    fold: NotesFold,
    cardTop: () -> Float,
) {
    val (expanded, scroll) = fold
    val open = remember { Animatable(if (expanded) 1f else 0f) }
    // the preview's height and the whole's, as last measured
    val heights = remember { IntArray(2) }
    val headerEdge = with(LocalDensity.current) { HEADER_EDGE.toPx() }
    LaunchedEffect(expanded) {
        val follow = !expanded && cardTop() < headerEdge
        var last = heightAt(heights, open.value)
        var owed = 0f
        open.animateTo(if (expanded) 1f else 0f, tween(FOLD_MS, easing = FastOutSlowInEasing)) {
            val now = heightAt(heights, value)
            if (follow) {
                owed += now - last
                owed -= scroll.dispatchRawDelta(owed)
            }
            last = now
        }
    }
    val whole by remember { derivedStateOf { open.value > 0f } }
    // the whole starts with exactly what the preview shows, so the words stay where they are and are only uncovered
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        content = {
            NotesList(app, builds.take(1), collapsed = true, alpha = { if (open.value == 0f) 1f else 0f })
            if (whole || expanded) {
                NotesList(app, builds, collapsed = false, alpha = { if (open.value == 0f) 0f else 1f })
            }
        },
    ) { measurables, constraints ->
        val placeables =
            measurables.map {
                it.measure(
                    constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                )
            }
        placeables.forEachIndexed { index, placeable -> heights[index] = placeable.height }
        if (placeables.size == 1) heights[1] = heights[0]
        layout(constraints.maxWidth, heightAt(heights, open.value).roundToInt()) {
            placeables.forEach { it.place(0, 0) }
        }
    }
}

private fun heightAt(
    heights: IntArray,
    open: Float,
): Float = heights[0] + (heights[1] - heights[0]) * open

// what to lay out when the picked builds change: the new list, plus the ones leaving so they can fold away. Builds in
// both keep their place; when nothing is shared the new ones go on top, so they appear where they'll stay
internal fun <T, K> stagedBuilds(
    previous: List<T>,
    next: List<T>,
    id: (T) -> K,
): List<T> {
    val places = next.map(id).withIndex().associate { it.value to it.index }
    val leaving = previous.filter { id(it) !in places }
    if (leaving.size == previous.size) return next + leaving
    val staged = mutableListOf<T>()
    var taken = 0
    previous.forEach { old ->
        val place = places[id(old)]
        if (place == null) {
            staged += old
        } else {
            while (taken <= place) staged += next[taken++]
        }
    }
    return staged + next.drop(taken)
}

private fun buildId(build: ArtifactInfo) = build.versionName to build.buildId

@Composable
private fun NotesList(
    app: AppProfile,
    builds: List<ArtifactInfo>,
    collapsed: Boolean,
    alpha: () -> Float,
) {
    val last = remember { arrayOf(builds) }
    val staged = remember(builds) { stagedBuilds(last[0], builds, ::buildId).also { last[0] = builds } }
    // what's there when the list first shows is simply there; only later arrivals animate in
    val settled = remember { booleanArrayOf(false) }
    Column(modifier = Modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha() }) {
        if (builds.isEmpty()) NotesBody(text = MISSING, collapsed = collapsed)
        staged.forEach { build ->
            key(buildId(build)) {
                val shown = remember { MutableTransitionState(!settled[0]) }
                shown.targetState = builds.any { buildId(it) == buildId(build) }
                StagedNotes(app, builds, build, collapsed, shown)
            }
        }
    }
    SideEffect { settled[0] = true }
}

// one build's notes, opening or folding away on its own while the others hold still
@Composable
private fun StagedNotes(
    app: AppProfile,
    builds: List<ArtifactInfo>,
    build: ArtifactInfo,
    collapsed: Boolean,
    shown: MutableTransitionState<Boolean>,
) {
    // on its way out it keeps the words and the rule it had
    var notes by remember { mutableStateOf<String?>(null) }
    var ruled by remember { mutableStateOf(false) }
    if (shown.targetState) {
        notes = notesFor(app, builds, build)
        ruled = builds.lastOrNull()?.let { buildId(it) != buildId(build) } == true
    }
    AnimatedVisibility(
        visibleState = shown,
        enter = fadeIn(tween(ENTER_MS, ENTER_DELAY_MS)) + expandVertically(SwapMotion, expandFrom = Alignment.Top),
        exit = fadeOut(tween(EXIT_MS)) + shrinkVertically(SwapMotion, shrinkTowards = Alignment.Top),
    ) {
        Column {
            BuildNotes(build = build, notes = notes, collapsed = collapsed)
            if (ruled) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = NOTES_DIVIDER_ALPHA),
                )
            }
        }
    }
}
