package dev.cl0ud9.krate.ui.navigation

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.cl0ud9.krate.domain.model.AppProfile

// an app's icon flying from wherever it was tapped into its App Details page, and back there on the way out. Every icon
// that can open a page is tagged with its place; the tap remembers that place, and only the page it opens links to
// it, so an app shown twice on one screen, or a page opened from a notification or a link, never flies the wrong one
internal val LocalSharedTransition = staticCompositionLocalOf<SharedTransitionScope?> { null }
internal val LocalNavAnimation = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

// how this page is moving: coming in (on the way back, for a tab), going out, and whether it's the top page yet
internal val LocalPageTrip = staticCompositionLocalOf<PageTrip?> { null }

internal class PageTrip(
    val entering: State<Boolean>,
    val leaving: State<Boolean>,
    val onTop: State<Boolean>,
)

// whether the page the icon is on is being scrolled, or already is: a flight that is still landing would otherwise go
// on towards where the icon's slot was a moment ago, trailing behind the card as it moves, drawn over the page and
// clipped like a list icon, so the icon seems to slip away and come back. A scroll ends the flight where it is
internal val LocalPageScrolled = staticCompositionLocalOf<State<Boolean>?> { null }

// the size the app's page shows its icon at, which the flight home starts from
internal val PageIconSize = 56.dp

private const val ICON_DAMPING = 0.82f

private const val ICON_STIFFNESS = 380f
private const val BADGE_RETURN_MS = 180
private const val BADGE_RETURN_SCALE = 0.6f

// a tap older than this belongs to a page that never opened, so it isn't carried over to the next one
private const val ORIGIN_TTL_MS = 1_500L

// an icon partly tucked under a tab's header doesn't fly: the flight would start with the hidden part drawn over the
// header for a frame, so the page just slides in and out over the row instead
private const val MIN_SIGHT = 0.9f

// where a tab's list panel starts; read while icons fly
internal object IconFlight {
    var panelTop = 0f

    // how much of a list icon is showing above the panel, worked out when it's tapped rather than on every frame
    fun sight(key: String): Float {
        val coordinates = BackFlight.rows[key]?.takeIf { it.isAttached } ?: return 1f
        val full = coordinates.size.height
        // window bounds come back already cut by the list panel, so their share of the full height is what shows
        return if (full > 0) coordinates.boundsInWindow().height / full else 1f
    }

    // icons that have started flying into a page, counted for the test that no icon flies in twice
    var arrivals = 0
}

// a flying icon passes under a tab's header like the list does, instead of over it: it rises out from under the header
// on the way to a page and tucks back under it on the way back
private object BelowPanelClip : SharedTransitionScope.OverlayClip {
    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState,
        bounds: Rect,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path? {
        val top = IconFlight.panelTop
        if (bounds.top >= top) return null
        return Path().apply { addRect(Rect(bounds.left, top, bounds.right, maxOf(top, bounds.bottom))) }
    }
}

internal object SharedIconOrigin {
    private var appId: String? = null
    private var place: String? = null
    private var at = 0L

    fun tapped(
        appId: String,
        place: String,
    ) {
        this.appId = appId
        // partly tucked under the header: no flight either way, the page just slides in and out over it
        this.place = place.takeIf { IconFlight.sight(iconKey(appId, place)) >= MIN_SIGHT }
        at = SystemClock.uptimeMillis()
    }

    // the place an App Details page for this app was opened from, once
    fun take(appId: String): String? {
        val fresh = this.appId == appId && SystemClock.uptimeMillis() - at < ORIGIN_TTL_MS
        val taken = place.takeIf { fresh }
        this.appId = null
        place = null
        return taken
    }
}

// a destination's own enter and exit, for the icons inside it to fly with
@Composable
internal fun AnimatedVisibilityScope.WithNavAnimation(
    entry: NavBackStackEntry,
    navController: NavHostController,
    content: @Composable () -> Unit,
) {
    val scope = this
    val current = navController.currentBackStackEntryAsState()
    val trip =
        remember(entry) {
            fun moving() = scope.transition.currentState != scope.transition.targetState
            PageTrip(
                entering = derivedStateOf { moving() && scope.transition.targetState == EnterExitState.Visible },
                leaving = derivedStateOf { moving() && scope.transition.targetState == EnterExitState.PostExit },
                // a back swipe leaves the page being dragged away on top until the finger lets go
                onTop = derivedStateOf { current.value?.id == entry.id },
            )
        }
    CompositionLocalProvider(LocalNavAnimation provides this, LocalPageTrip provides trip, content = content)
}

private fun iconKey(
    appId: String,
    place: String,
) = "app-icon/$place/$appId"

// on an icon that opens its app's page from [place]. Going in, it flies there as a shared element; coming back, it
// stays hidden while its icon is still in the page, then the page's icon flies home to it once the page is going
@Composable
internal fun Modifier.sharedAppIcon(
    appId: String,
    place: String,
): Modifier {
    val key = iconKey(appId, place)
    val trip = LocalPageTrip.current
    if (trip != null) {
        LaunchedEffect(key) {
            snapshotFlow { trip.entering.value && trip.onTop.value }.collect { home ->
                if (home) BackFlight.launch(key)
            }
        }
        // a very quick swipe can have the page "entering" for less than a frame, so the flight also goes when it's
        // back on top after being covered: only then, so a row drawn again under an open page never launches one
        LaunchedEffect(key) {
            var covered = false
            snapshotFlow { trip.onTop.value }.collect { onTop ->
                if (!onTop) {
                    covered = true
                } else if (covered) {
                    BackFlight.launch(key)
                }
            }
        }
    }
    val placed = remember(key) { arrayOfNulls<LayoutCoordinates>(1) }
    // the map outlives every screen, so a row that leaves takes its entry with it instead of holding its whole screen
    DisposableEffect(key) {
        onDispose {
            if (BackFlight.rows[key] === placed[0]) {
                BackFlight.rows.remove(key)
                BackFlight.rowLeft(key)
            }
        }
    }
    val place =
        Modifier.onGloballyPositioned { coordinates ->
            placed[0] = coordinates
            BackFlight.rows[key] = coordinates
        }
    return this
        .then(place)
        .graphicsLayer {
            val inPage = BackFlight.armed?.key == key && trip?.entering?.value == true
            alpha = if (inPage || BackFlight.flying?.key == key) 0f else 1f
        }.sharedIconFor(key) { trip?.entering?.value != true }
}

// on the icon at the top of App Details; links to wherever the page was opened from, if anywhere
@Composable
internal fun Modifier.sharedDetailsIcon(app: AppProfile): Modifier {
    val place = remember(app.id) { SharedIconOrigin.take(app.id) } ?: return this
    val key = iconKey(app.id, place)
    val trip = LocalPageTrip.current
    // always armed, wherever the icon has scrolled to: whether it can fly is decided when the page goes, from where
    // the icon is by then, not from where it happened to be a frame earlier. Dragging the page shrinks and moves it,
    // so an icon tucked under the bar used to arm only on a slow drag and not at all on a quick one
    val scrolled = LocalPageScrolled.current
    val armed = remember(key) { BackFlight.Armed(key, app) }
    DisposableEffect(armed) {
        BackFlight.armed = armed
        onDispose { if (BackFlight.armed === armed) BackFlight.armed = null }
    }
    val flight = remember(key) { ArrivalFlight() }
    return onGloballyPositioned { coordinates -> armed.from = coordinates }
        .graphicsLayer { alpha = if (BackFlight.flying?.key == key) 0f else 1f }
        // only while the page is arriving, and only until it's touched: at rest there is nothing for the icon to fly to
        .sharedIconFor(
            key,
        ) { flight.linked(entering = trip?.entering?.value == true, touched = scrolled?.value == true) }
}

// the page's icon flying in: while the page arrives, and never again once a touch has ended it. A swipe down at the
// top doesn't scroll, so letting go looks untouched again and would start a second flight from the list row
internal class ArrivalFlight {
    private var ended = false
    private var flying = false

    fun linked(
        entering: Boolean,
        touched: Boolean,
    ): Boolean {
        if (touched) ended = true
        val now = entering && !ended
        if (now && !flying) IconFlight.arrivals++
        flying = now
        return now
    }
}

// a shared element only on the way in: [linked] is false for a trip back, which BackFlight flies instead
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Modifier.sharedIconFor(
    key: String,
    linked: () -> Boolean,
): Modifier {
    val shared = LocalSharedTransition.current
    val animation = LocalNavAnimation.current
    if (shared == null || animation == null || !linked()) return this
    return with(shared) {
        this@sharedIconFor.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = animation,
            boundsTransform = IconBounds,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit),
            clipInOverlayDuringTransition = BelowPanelClip,
        )
    }
}

// a badge on an app's icon: hidden the moment an icon starts flying and back once it has landed, so a badge never sits
// alone in its row while its icon is still on the way, or under the icon as it passes
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.hiddenWhileIconsFly(): Modifier {
    val flying = LocalSharedTransition.current?.isTransitionActive == true || BackFlight.flying != null
    val shownState =
        animateFloatAsState(
            targetValue = if (flying) 0f else 1f,
            animationSpec = if (flying) snap() else tween(BADGE_RETURN_MS),
            label = "badgeShown",
        )
    return graphicsLayer {
        val shown = shownState.value
        alpha = shown
        scaleX = BADGE_RETURN_SCALE + (1f - BADGE_RETURN_SCALE) * shown
        scaleY = scaleX
    }
}

// a little give at the end of the flight, like Krate's other springs
@OptIn(ExperimentalSharedTransitionApi::class)
private val IconBounds =
    BoundsTransform {
        _: Rect,
        _: Rect,
        ->
        spring(ICON_DAMPING, ICON_STIFFNESS, Rect.VisibilityThreshold)
    }
