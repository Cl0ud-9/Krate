package dev.cl0ud9.krate.ui.navigation

import android.annotation.SuppressLint
import android.util.Log
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.cl0ud9.krate.data.settings.DEFAULT_NAV_BAR_CORNER_RADIUS
import dev.cl0ud9.krate.domain.model.LaunchTab
import dev.cl0ud9.krate.domain.model.NavBarStyle
import dev.cl0ud9.krate.domain.repository.SettingsRepository
import dev.cl0ud9.krate.platform.appContainer
import dev.cl0ud9.krate.ui.util.LocalScrollClaim
import dev.cl0ud9.krate.ui.util.ScrollClaim
import dev.cl0ud9.krate.ui.util.isShortScreen
import dev.cl0ud9.krate.ui.util.resetsScrollClaim
import kotlinx.coroutines.flow.first

private const val TAG = "KrateNav"

internal const val APPEARANCE_ROUTE = "settings/appearance"

// the tabs always start on Home synchronously (KrateNavHost below) - this applies the
// user's real preferred tab ONE time, once the DataStore read resolves, tracked by a rememberSaveable
// flag so a later recreation (process death while the app was, say, on App Details) never re-fires
// this and clobbers whatever backstack NavController itself already restored. hasPendingRoute lets a
// notification-tap deep link (ApplyPendingRoute below) win over this: without it, a cold start via
// notification on a phone with a non-Home default launch tab could navigate to the deep-linked app
// screen first, then get yanked back to the preferred tab the instant the DataStore read finishes a
// moment later - two competing first-navigations racing, deep link should always take priority
@Composable
private fun ApplyDefaultLaunchTabOnce(
    tabs: TabsState,
    settingsRepository: SettingsRepository,
    savedLaunchTab: LaunchTab?,
    hasPendingRoute: Boolean,
) {
    // the tabs start on Home immediately (see KrateNavGraph below) rather than waiting on
    // this DataStore read - gating NavHost's own existence on it meant every cold start (including
    // reopening from Recents after Android killed the process mid-download) hit a real frame-or-more
    // gap with no NavHost/NavController in the tree at all, before this app ever had "always land on
    // Home instead of resuming" reported against it. Once this loads, applyDefaultLaunchTab below
    // redirects ONE time on a genuinely fresh launch, tracked by appliedDefaultLaunchTab so a
    // restored backstack from a previous session (e.g. still on an App Details page) is never
    // clobbered by this running again after process death
    val defaultLaunchTab by
        settingsRepository.observeDefaultLaunchTab().collectAsStateWithLifecycle(initialValue = savedLaunchTab)
    var applied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(defaultLaunchTab, hasPendingRoute) {
        if (applied) return@LaunchedEffect
        if (hasPendingRoute) {
            applied = true
            return@LaunchedEffect
        }
        val tab = defaultLaunchTab ?: return@LaunchedEffect
        applied = true
        val route = tab.toRoute()
        if (route != KrateDestination.HOME.route) tabs.jumpTo(route)
    }
}

// a notification tap (download-complete, update-available, Update All result) carries a target
// route - re-fires on every new non-null value (not gated to once), since each future notification
// tap should navigate again, not just the first one this composition ever sees
@Composable
private fun ApplyPendingRoute(
    navController: NavHostController,
    pendingRoute: String?,
    onRouteHandled: () -> Unit,
) {
    LaunchedEffect(pendingRoute) {
        val route = pendingRoute ?: return@LaunchedEffect
        // on a cold start this can run before the screens have composed and given navigation its graph
        navController.currentBackStackEntryFlow.first()
        navController.navigateFromOutside(route)
        onRouteHandled()
    }
}

// only the bottom bar lives at this shared level now - it doesn't transition per-route, it just
// shows/hides, so it has no reason to sit inside NavHost's animated content. the top bar used to
// live here too, but that was the actual bug behind "the header doesn't move with the back swipe":
// Navigation Compose 2.9's NavHost drives its enter/exit transitions from the live predictive-back
// gesture progress (the screen follows your finger in real time on Android 14+), and that progress
// is only ever wired up to composables INSIDE NavHost. A top bar hoisted out here never saw that
// progress at all, so it just sat frozen for the whole drag and snapped once the gesture settled -
// no transitionSpec on the outside could fix that, because the problem was never which animation
// played, it was that the header wasn't part of the animated subtree in the first place
@Composable
fun KrateNavHost(
    navController: NavHostController = rememberNavController(),
    pendingRoute: String? = null,
    onRouteHandled: () -> Unit = {},
) {
    val tabs = rememberTabs()
    ApplyPendingRoute(navController, pendingRoute, onRouteHandled)
    SharedSuggestionSheet(navController)

    val backStackEntry by navController.currentBackStackEntryAsState()
    TrackLiveNavigation(navController, backStackEntry, tabs.selected)
    val showBottomBar = backStackEntry?.destination?.route == TABS_ROUTE

    // Settings > Appearance's toggles - read directly here rather than through a
    // KrateNavHost-specific ViewModel, matching the same lightweight pattern AppRoot already uses
    // for the onboarding-completed flag in KrateActivity.kt
    val context = LocalContext.current
    val settingsRepository = remember(context) { context.appContainer().settingsRepository }
    // starts from the saved values, so a cold start or rotation never shows the bar morphing from a default
    val saved = remember(settingsRepository) { settingsRepository.currentSettings() }
    val navBarStyle by settingsRepository.observeNavBarStyle().collectAsStateWithLifecycle(
        initialValue = saved?.navBarStyle ?: NavBarStyle.FLOATING_PILL,
    )
    val navBarCornerRadius by
        settingsRepository.observeNavBarCornerRadius().collectAsStateWithLifecycle(
            initialValue = saved?.navBarCornerRadius ?: DEFAULT_NAV_BAR_CORNER_RADIUS,
        )
    val navBarCompactMode by settingsRepository.observeNavBarCompactMode().collectAsStateWithLifecycle(
        initialValue = saved?.navBarCompactMode ?: false,
    )
    // the screens are recorded into a layer the glass bar reads from; no glass, no recording
    val glassBackdrop = rememberLayerBackdrop()
    val glass = rememberLiquidGlass(settingsRepository, saved?.liquidGlass ?: false)
    ApplyDefaultLaunchTabOnce(tabs, settingsRepository, saved?.defaultLaunchTab, pendingRoute != null)

    // continuous progress rather than a plain boolean - lets the bar slide fully off/on screen
    // instead of popping in and out the instant a route change flips showBottomBar. Tracks the
    // exact same duration/easing as the detail screen's own push/pop transition (DetailTransitions.kt)
    // rather than an independently-picked number - two animations racing to different finish lines
    // is what read as rushed/uncoordinated rather than one fluid motion
    // read only while drawing the bar, so its slide never recomposes this host or the bar on each frame
    val navBarVisibility = rememberNavBarVisibility(showBottomBar)
    // stays composed for the whole slide-out, not just while showBottomBar is true, otherwise the
    // bar would be yanked out of the tree mid-animation instead of finishing its slide
    val barStillOut by remember { derivedStateOf { navBarVisibility.value > NAV_BAR_VISIBILITY_EPSILON } }
    val renderBottomBar = showBottomBar || barStillOut

    // measured by the bar itself, only to slide it off screen by its own height
    val barHeightPx = remember { mutableIntStateOf(0) }
    // tabs run behind the bar and pad their own lists by its footprint, so the bar floats over the content
    // the shorter, icon-only bar when chosen for the pill, and always on a phone on its side
    val barCompact = isShortScreen() || (navBarCompactMode && navBarStyle == NavBarStyle.FLOATING_PILL)
    val navBarClearance = navBarFootprint(barCompact, floating = navBarStyle == NavBarStyle.FLOATING_PILL)
    val barGlass = glassBackdrop.takeIf { glass }
    val navBar = NavBarAppearance(navBarStyle, navBarCornerRadius, barCompact, barGlass)

    ProvideNavLocals(navBarClearance, glass) {
        // contentWindowInsets defaults to WindowInsets.systemBars, which would reserve the status
        // bar's top inset here AND again inside every TabScreen/DetailScreen's own TopAppBar (that's
        // the default inset every M3 TopAppBar carries) - zeroing it out here leaves exactly one
        // place (each screen's own top bar) consuming it, instead of double-padding every title down
        // arriving from a notification, whatever screen was up stays hidden until the target one replaces it
        val covered = pendingRoute != null && ArrivalFromOutside.active
        Scaffold(
            modifier = Modifier.graphicsLayer { alpha = if (covered) 0f else 1f },
            bottomBar = {
                if (renderBottomBar) {
                    KrateBottomBar(
                        navController,
                        tabs.route,
                        navBar,
                        { navBarVisibility.value },
                        barHeightPx,
                    )
                }
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { innerPadding ->
            KrateNavGraph(
                navController = navController,
                tabs = tabs,
                modifier =
                    Modifier
                        .padding(top = innerPadding.calculateTopPadding())
                        // recorded only while the bar is there to show it: a pushed page has no bar
                        .glassSource(barGlass.takeIf { renderBottomBar }, MaterialTheme.colorScheme.background),
            )
        }
    }
}

// how far the bottom bar is on screen, 0 to 1, moving with the detail screens' own push and pop
@Composable
private fun rememberNavBarVisibility(showBottomBar: Boolean): State<Float> =
    animateFloatAsState(
        targetValue = if (showBottomBar) 1f else 0f,
        animationSpec =
            if (ArrivalFromOutside.active) {
                snap()
            } else {
                tween(
                    DETAIL_TRANSITION_MS,
                    easing = M3EmphasizedEasing,
                )
            },
        label = "NavBarVisibility",
    )

// lets a notification tap reach the running nav host, and ends an arrival from outside once its screen is in place
@Composable
private fun TrackLiveNavigation(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry?,
    tab: Int,
) {
    DisposableEffect(navController) {
        LiveNavigation.controller = navController
        onDispose { if (LiveNavigation.controller === navController) LiveNavigation.controller = null }
    }
    // an arrival from outside ends two frames after its screen is in place: the one that swaps it in, and its draw
    LaunchedEffect(backStackEntry, tab) {
        if (ArrivalFromOutside.active) {
            repeat(2) { withFrameNanos { } }
            ArrivalFromOutside.disarm()
        }
    }
}

// the running nav controller, so a notification tap can switch screens before Krate's window draws again; that way
// the system's expand-from-notification animation grows into the target screen itself instead of an empty window
internal object LiveNavigation {
    // set only while its nav host is on screen and cleared as it leaves, so it can't outlive the screen
    @SuppressLint("StaticFieldLeak")
    @Volatile
    var controller: NavHostController? = null

    // false when there's no running nav host yet (a cold start), which then goes through the pending route
    fun open(route: String): Boolean {
        val navController = controller ?: return false
        navController.navigateFromOutside(route)
        return true
    }
}

// a notification's target: a tab is switched to the way the bottom bar does it, never stacked over another tab (which
// left the tabs' saved history tangled), and any other screen opens on top unless it's already the one showing;
// compared with its arguments, so a notification for one app opens it even over another app's details
internal fun NavHostController.navigateFromOutside(route: String) {
    when {
        KrateBottomNavDestinations.any { it.route == route } -> navigateToTab(route)
        // a route this version doesn't have (an old notification, say) leaves you where you are
        currentBackStackEntry?.let(::currentRouteOf) != route ->
            runCatching { navigate(route) }.onFailure { problem ->
                Log.w(TAG, "couldn't open $route", problem)
                ArrivalFromOutside.disarm()
            }
    }
}

// bundles the three Settings > Appearance nav-bar toggles into one param, purely to keep
// KrateBottomBar under detekt's parameter-count threshold without losing each value's own name
// at the call site - cornerRadius only applies to FLOATING_PILL; compactMode is the resolved one, style included
internal data class NavBarAppearance(
    val style: NavBarStyle,
    val cornerRadius: Int,
    val compactMode: Boolean,
    // the screens behind it, when the bar is liquid glass
    val glass: LayerBackdrop? = null,
)

private const val NAV_BAR_VISIBILITY_EPSILON = 0.001f

// the landscape camera cutout and a sideways 3-button nav bar; content stays clear, backgrounds don't
internal val SideInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

@Composable
private fun KrateNavGraph(
    navController: NavHostController,
    tabs: TabsState,
    modifier: Modifier = Modifier,
) {
    // shared so an app's icon can fly from a list into its page
    SharedTransitionLayout(modifier = modifier) {
        CompositionLocalProvider(LocalSharedTransition provides this) {
            // an icon flying home from an app's page, drawn over the pages
            Box {
                NavHost(
                    navController = navController,
                    startDestination = TABS_ROUTE,
                    // the pushed pages bring their own; these are for the tabs under them
                    enterTransition = { underPageEnter(navController) },
                    exitTransition = { underPageExit() },
                    popEnterTransition = { underPageEnter(navController) },
                    popExitTransition = { underPageExit() },
                    // a back swipe plays the same animation as the back button; left unset, it shrinks the page to 70%
                    predictivePopEnterTransition = { underPageSwipeEnter() },
                    predictivePopExitTransition = { underPageSwipeExit() },
                ) {
                    tabsDestination(navController, tabs)
                    settingsDestination(navController)
                    appearanceDestination(navController)
                    settingsPageDestinations(navController)
                    appDetailsDestination(navController)
                }
                BackFlightOverlay()
            }
        }
    }
}

// the three tabs as one screen, so the depth effect of a page pushed over them covers whichever is showing
@Composable
internal fun AnimatedContentScope.TabsScreen(
    navController: NavHostController,
    entry: NavBackStackEntry,
    content: @Composable () -> Unit,
) {
    val depth = rememberDepthEffect(navController, entry)
    Box(modifier = Modifier.fillMaxSize().then(depth.contentModifier)) {
        content()
        // skipped entirely at rest (isDimVisible == false) rather than always drawn transparent -
        // one less full-screen layer on every tab, every frame, while nothing is actually covering
        // it. alpha itself is read as depth.dimAlpha.value inside the layer lambda, not passed in
        // as a plain Float, so the fade doesn't force this whole composable to recompose every frame
        if (depth.isDimVisible) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .dimmedBy(depth.dimAlpha),
            )
        }
    }
}

// a tab's own top bar + opaque content, composed as one subtree so the header slides with the content below it.
// titleIcon and subtitle are Home's Krate mark and launch greeting - the other tabs are title-only
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabScreen(
    title: String,
    titleIcon: Painter? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    // solid, with glass on too: the page sliding in has to cover the one under it
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val header: @Composable () -> Unit = {
            TabHeader(title = title, icon = titleIcon, subtitle = subtitle, actions = actions)
        }
        TabFrame(glass = LocalLiquidGlass.current, header = header, content = content)
    }
}

// same reasoning as TabScreen for the depth effect, but no tint wash and no static bar - detail
// screens are plain, and the heading here rides up with the content as the user scrolls instead
// of sitting fixed, fading its own background in only once collapsed
@Suppress("LongParameterList")
@Composable
internal fun AnimatedContentScope.DetailScreen(
    title: String,
    navController: NavHostController,
    entry: NavBackStackEntry,
    onBack: () -> Unit,
    action: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable (scrollState: ScrollState, topContentPadding: Dp) -> Unit,
) {
    val depth = rememberDepthEffect(navController, entry)
    val scrollState = rememberScrollState()
    val headerState = rememberCollapsingHeaderState(scrollState)
    val scrollClaim = remember { ScrollClaim() }
    // the page under its header, for the header to turn to glass over once it collapses; fully open, the header
    // covers only the page's plain background, so neither the glass nor the recording behind it runs
    val collapsing by remember { derivedStateOf { headerState.collapseFraction > 0f } }
    val pageGlass = rememberPageGlass()?.takeIf { collapsing }
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .resetsScrollClaim(scrollClaim)
                .nestedScroll(collapsingHeaderNestedScrollConnection(headerState, scrollState, scrollClaim))
                // background has to sit AFTER (inside) the depth effect's own graphicsLayer, not
                // before it - a draw modifier chained before a graphicsLayer paints to the layer
                // behind it, so it would never actually be clipped by that layer's rounded corners
                .then(depth.contentModifier)
                .background(MaterialTheme.colorScheme.surface),
    ) {
        CompositionLocalProvider(
            LocalScrollClaim provides scrollClaim,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .followsHeader(headerState)
                        .glassSource(
                            pageGlass,
                            MaterialTheme.colorScheme.surface,
                        ).windowInsetsPadding(SideInsets),
            ) {
                content(scrollState, headerState.expandedHeight)
            }
        }
        CollapsingDetailHeader(
            title = title,
            state = headerState,
            onBack = onBack,
            glass = pageGlass,
            action = action,
        )
        if (depth.isDimVisible) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .dimmedBy(depth.dimAlpha),
            )
        }
    }
}
