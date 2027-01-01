package dev.cl0ud9.krate.ui.navigation

import android.os.SystemClock
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt

// the three tabs are one screen in navigation, kept loaded side by side, so switching only moves pages that already
// exist: nothing is built on the way, and a second tap mid-slide turns the pages round instead of skipping
internal const val TABS_ROUTE = "tabs"

// whether this page is the tab in front; a page kept loaded out of sight must not raise anything over the screen
internal val LocalTabInFront = compositionLocalOf { true }

// critically damped, so it never swings past the page it's heading for
private const val SLIDE_STIFFNESS = 380f
private const val SLIDE_THRESHOLD = 0.001f

// the other tabs are built one at a time once the first has settled, so opening Krate costs no more than it did
private const val WARM_UP_MS = 700L
private const val WARM_UP_STEP_MS = 250L

// and only once the screen has been left alone this long, so building one can't land in the middle of a scroll
private const val QUIET_MS = 700L

internal class TabsState(
    initial: Int,
) {
    val count = KrateBottomNavDestinations.size

    var selected by mutableIntStateOf(initial)
        private set

    val route: String get() = KrateBottomNavDestinations[selected].route

    // bumped whenever the pages have somewhere new to move to
    var turn by mutableIntStateOf(0)
        private set

    // pages built so far
    var built by mutableStateOf(setOf(initial))
        private set

    // the tabs stand side by side in their own order, and this is how far along that strip the screen is looking
    var position by mutableFloatStateOf(initial.toFloat())
        private set

    // kept from one slide to the next, so a tap mid-slide carries the movement on instead of starting it again
    private var velocity = 0f

    // a page was built for this move, so it waits for that before setting off
    private var fresh = false

    // those on screen; changes only as a page comes into view or leaves it, however often the strip moves
    val shown by derivedStateOf { (0 until count).filter { abs(it - position) < 1f }.toSet() }

    fun select(route: String) {
        val index = KrateBottomNavDestinations.indexOfFirst { it.route == route }
        if (index < 0 || index == selected) return
        selected = index
        buildThrough(index)
        turn++
    }

    // the launch tab, put straight in front with no slide
    fun jumpTo(route: String) {
        val index = KrateBottomNavDestinations.indexOfFirst { it.route == route }
        if (index < 0) return
        selected = index
        build(index)
        stand()
        turn++
    }

    fun build(index: Int) {
        built = built + index
    }

    // every page between here and there goes past, so each has to exist
    private fun buildThrough(index: Int) {
        val here = position.roundToInt()
        val needed = (minOf(here, index)..maxOf(here, index)).toSet()
        fresh = !built.containsAll(needed)
        built = built + needed
    }

    private fun stand() {
        position = selected.toFloat()
        velocity = 0f
    }

    // the screen is gone (an app's page is over it), so coming back builds only the tab in front at first
    fun forgetPages() {
        stand()
        built = setOf(selected)
    }

    suspend fun slide() {
        if (fresh) {
            fresh = false
            // composing it takes a frame or two, which the slide's clock would otherwise run through unseen
            repeat(2) { withFrameNanos { } }
        }
        val spec = spring(Spring.DampingRatioNoBouncy, SLIDE_STIFFNESS, SLIDE_THRESHOLD)
        animate(position, selected.toFloat(), velocity, spec) { value, speed ->
            position = value.coerceIn(0f, count - 1f)
            velocity = speed
        }
    }

    // a back swipe let go of before it got anywhere
    fun settle() {
        turn++
    }

    // a back swipe towards Home, following the finger along the strip
    fun peekHome(progress: Float) {
        if (selected == 0) return
        built = built + (0..selected)
        velocity = 0f
        position = selected * (1f - progress)
    }

    companion object {
        val Saver = Saver<TabsState, Int>(save = { it.selected }, restore = { TabsState(it) })
    }
}

// the running tabs, for the taps and notifications that reach them from outside composition
internal object LiveTabs {
    var state: TabsState? = null
}

@Composable
internal fun rememberTabs(): TabsState {
    val tabs = rememberSaveable(saver = TabsState.Saver) { TabsState(0) }
    DisposableEffect(tabs) {
        LiveTabs.state = tabs
        onDispose { if (LiveTabs.state === tabs) LiveTabs.state = null }
    }
    return tabs
}

// shared by the bottom nav bar and any in-content shortcut to a tab (Home's "View updates" CTA)
internal fun NavHostController.navigateToTab(route: String) {
    // arriving from a notification, the system's own animation is the transition
    LiveTabs.state?.run { if (ArrivalFromOutside.active) jumpTo(route) else select(route) }
    // from a pushed page (Settings, App Details), going to a tab is going back to the tabs underneath
    if (currentBackStackEntry?.destination?.route != TABS_ROUTE) popBackStack(TABS_ROUTE, inclusive = false)
}

@Composable
internal fun TabsHost(
    tabs: TabsState,
    // false while a pushed page is over the tabs, which then owns Back
    inFront: Boolean,
    page: @Composable (KrateDestination) -> Unit,
) {
    val focus = LocalFocusManager.current
    LaunchedEffect(tabs.turn) {
        // a page left behind stays loaded, so whatever had the keyboard up there has to let go of it
        focus.clearFocus()
        tabs.slide()
    }
    val touched = remember { longArrayOf(0L) }
    LaunchedEffect(tabs) {
        delay(WARM_UP_MS)
        repeat(tabs.count) {
            while (SystemClock.uptimeMillis() - touched[0] < QUIET_MS) delay(WARM_UP_STEP_MS)
            tabs.build(it)
            delay(WARM_UP_STEP_MS)
        }
    }
    DisposableEffect(tabs) { onDispose { tabs.forgetPages() } }
    BackToHome(tabs, inFront)
    TabsLayout(tabs, Modifier.notingTouches(touched), page)
}

// only watches: every touch still goes where it was going
private fun Modifier.notingTouches(last: LongArray): Modifier =
    pointerInput(last) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                last[0] = SystemClock.uptimeMillis()
            }
        }
    }

// Back from another tab goes to Home, which a back swipe shows on its way
@Composable
private fun BackToHome(
    tabs: TabsState,
    inFront: Boolean,
) {
    PredictiveBackHandler(enabled = inFront && tabs.selected != 0) { events ->
        try {
            events.collect { tabs.peekHome(it.progress) }
            tabs.select(KrateDestination.HOME.route)
        } catch (cancelled: CancellationException) {
            tabs.settle()
            throw cancelled
        }
    }
}

@Composable
private fun TabsLayout(
    tabs: TabsState,
    modifier: Modifier,
    page: @Composable (KrateDestination) -> Unit,
) {
    Layout(
        content = {
            KrateBottomNavDestinations.forEachIndexed { index, destination ->
                if (index in tabs.built) {
                    key(destination.route) { TabPage(front = index == tabs.selected) { page(destination) } }
                }
            }
        },
        modifier = modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val indexes = KrateBottomNavDestinations.indices.filter { it in tabs.built }
        val pages = indexes.zip(measurables.map { it.measure(constraints) })
        layout(constraints.maxWidth, constraints.maxHeight) {
            // a page out of sight is measured but never placed, so it isn't drawn, touched or read aloud
            pages.filter { (index, _) -> index in tabs.shown }.forEach { (index, placeable) ->
                placeable.placeWithLayer(0, 0) {
                    translationX = ((index - tabs.position) * constraints.maxWidth).roundToInt().toFloat()
                }
            }
        }
    }
}

// only the tab in front is resumed, so each still refreshes and clears its notices when visited; the others stay
// started, keeping up with what changes so they're ready as they slide in
@Composable
private fun TabPage(
    front: Boolean,
    content: @Composable () -> Unit,
) {
    val owner = rememberLifecycleOwner(maxLifecycle = if (front) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
    CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTabInFront provides front) {
        Box(modifier = Modifier.fillMaxSize()) { content() }
    }
}
