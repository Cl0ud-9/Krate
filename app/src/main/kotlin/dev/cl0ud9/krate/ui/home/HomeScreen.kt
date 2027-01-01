package dev.cl0ud9.krate.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.domain.model.AnnouncementItem
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.suggest.starterApps
import dev.cl0ud9.krate.platform.selfupdate.KrateUpdateStatus
import dev.cl0ud9.krate.platform.selfupdate.SelfUpdateState
import dev.cl0ud9.krate.platform.suggest.SuggestionStore
import dev.cl0ud9.krate.platform.workers.UpdateNoticeClearing
import dev.cl0ud9.krate.ui.components.AnnouncementCard
import dev.cl0ud9.krate.ui.components.FoldAway
import dev.cl0ud9.krate.ui.components.KrateMessage
import dev.cl0ud9.krate.ui.components.KratePullToRefreshBox
import dev.cl0ud9.krate.ui.components.KrateUpdateAnnouncementDialog
import dev.cl0ud9.krate.ui.components.LocalIntroPlaying
import dev.cl0ud9.krate.ui.components.LocalNavBarClearance
import dev.cl0ud9.krate.ui.components.RefreshFailureSnackbar
import dev.cl0ud9.krate.ui.components.WhatsNewDialog
import dev.cl0ud9.krate.ui.components.rememberRefreshMessageGlass
import dev.cl0ud9.krate.ui.navigation.LocalTabInFront
import dev.cl0ud9.krate.ui.navigation.glassSource
import dev.cl0ud9.krate.ui.util.ClearNoticesOnResume
import dev.cl0ud9.krate.ui.util.RefreshOnResume
import dev.cl0ud9.krate.ui.util.krateViewModel
import dev.cl0ud9.krate.voice.refreshFailedLine
import kotlinx.coroutines.delay

private val HOME_SECTION_GAP = 12.dp

// how things stand, the counts, the apps on the phone and what Krate last updated
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToApps: () -> Unit,
    onNavigateToUpdates: () -> Unit,
    onNavigateToApp: (String) -> Unit,
) {
    val viewModel =
        krateViewModel { container ->
            HomeViewModel(
                container.catalogRepository,
                container.installedPackageReader,
                container.krateUpdateChecker,
                container.githubCredentialStore,
                container.announcementDismissalStore,
                container.krateSelfUpdateInstaller,
                container.whatsNewTracker,
            )
        }
    val appContext = LocalContext.current.applicationContext
    val slipViewModel = krateViewModel { SlipViewModel(it, AndroidSlipPhone(appContext)) }
    TrackHomeInFront(slipViewModel::setInFront)
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    RefreshOnResume {
        viewModel.refresh()
        slipViewModel.refresh()
    }
    // the slip below lists what was updated while they were away
    ClearNoticesOnResume(UpdateNoticeClearing::clearAutoUpdatedNotice)
    HomePrompts(viewModel)

    // what's on this screen comes from the same catalog data Apps/Updates show, so a stale
    // manifest shows up here first - refreshFromNetwork() shares its result with every other screen
    // via the catalog repository's cache, so this pull is never wasted even if the user never leaves Home
    Box(modifier = Modifier.fillMaxSize()) {
        // the list, for the snackbar to turn to glass over
        val failures = remember { SnackbarHostState() }
        val pageGlass = rememberRefreshMessageGlass(failures)
        KratePullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = viewModel::refreshFromNetwork,
            modifier = Modifier.fillMaxSize().glassSource(pageGlass, MaterialTheme.colorScheme.background),
        ) {
            val nav = HomeNav(onNavigateToApp, onNavigateToApps, onNavigateToUpdates)
            HomeContent(viewModel, slipViewModel, nav)
        }
        val context = LocalContext.current
        RefreshFailureSnackbar(
            refreshFailed = viewModel.refreshFailed,
            message = {
                KrateMessage(
                    headline = refreshFailedLine(context),
                    detail = "Couldn't refresh, so this is what Krate saw last.",
                    icon = R.drawable.ic_cloud_off_rounded,
                    actionLabel = "Retry",
                )
            },
            onRetry = viewModel::refreshFromNetwork,
            glass = pageGlass,
            snackbarHostState = failures,
        )
    }
}

// held back while the post-setup intro plays, then shown the moment the Krate mark lands. One at a time: the notes
// of the update just installed first, and a newer one's announcement only once they're closed
@Composable
private fun HomePrompts(viewModel: HomeViewModel) {
    val updateAnnouncement by viewModel.updateAnnouncement.collectAsStateWithLifecycle()
    val selfUpdateState by viewModel.selfUpdateState.collectAsStateWithLifecycle()
    val whatsNew by viewModel.whatsNew.collectAsStateWithLifecycle()
    // Home stays loaded behind the other tabs, so these wait for it to be in front
    if (LocalIntroPlaying.current || !LocalTabInFront.current) return
    val notes = whatsNew
    if (notes != null) {
        WhatsNewDialog(release = notes, onDismiss = viewModel::dismissWhatsNew)
    } else {
        KrateUpdatePrompt(updateAnnouncement, selfUpdateState, viewModel)
    }
}

// how things stand, the reminders and whatever failed
@Composable
private fun HomeTop(
    needs: Needs?,
    checking: Boolean,
    onViewUpdates: () -> Unit,
    onCheckAgain: () -> Unit,
    actions: NeedsActions,
) {
    HomeAppear(order = 0) {
        Column {
            StatusHeroCard(needs, checking, onViewUpdates, onCheckAgain)
            // each brings its own gap above
            HomeReminders(gap = HOME_SECTION_GAP)
            NeedsYou(needs = needs, actions = actions, gap = HOME_SECTION_GAP)
        }
    }
}

// where Home's cards lead
private class HomeNav(
    val app: (String) -> Unit,
    val apps: () -> Unit,
    val updates: () -> Unit,
)

// the counts, the apps on the phone and what Krate last updated. With nothing on the phone and no history, the
// starters are the whole story
@Composable
private fun HomeShelf(
    board: HomeBoard?,
    starters: List<AppProfile>,
    suggestionsOn: Boolean,
    nav: HomeNav,
) {
    val gap = Modifier.padding(top = HOME_SECTION_GAP)
    if (board != null) {
        HomeAppear(order = 1) {
            val counts = Triple(board.catalogCount, board.apps.size, board.needs.pending)
            StatStrip(counts, nav.apps, nav.updates, gap)
        }
    }
    StarterApps(apps = starters, onOpenApp = nav.app, modifier = gap)
    if (board == null) return
    HomeAppear(order = 2) {
        Column {
            YourApps(board.apps, nav.app, nav.apps, HOME_SECTION_GAP)
            if (board.apps.isNotEmpty() || !board.slip.isEmpty || !suggestionsOn) {
                RecentUpdates(board.slip, nav.app, gap)
            }
        }
    }
}

// nothing from the shelf on the phone yet: a few good first apps, unless suggestions are turned off
@Composable
private fun rememberStarters(
    homeApps: List<HomeApp>?,
    enabled: Boolean,
): List<AppProfile> =
    remember(homeApps, enabled) {
        val apps = homeApps.orEmpty()
        if (apps.none { it.installed } && enabled) starterApps(apps.map { it.app }, emptySet()) else emptyList()
    }

@Composable
private fun HomeContent(
    viewModel: HomeViewModel,
    slipViewModel: SlipViewModel,
    nav: HomeNav,
) {
    val announcements by viewModel.announcements.collectAsStateWithLifecycle()
    val homeApps by viewModel.homeApps.collectAsStateWithLifecycle()
    val checking by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val board by slipViewModel.board.collectAsStateWithLifecycle()
    val suggestions by SuggestionStore.memory.collectAsStateWithLifecycle()
    val starters = rememberStarters(homeApps, suggestions.enabled)
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // the last section scrolls clear of the nav bar floating over the bottom
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalNavBarClearance.current),
    ) {
        // above the status line - these only exist when something needs the user's attention, and each brings its own
        // gap, so there's none when there are none and one going away closes up smoothly
        announcements.forEach { item ->
            key(item.announcement.id) {
                DismissibleAnnouncement(item, nav.app, viewModel::dismissAnnouncement)
            }
        }
        // once, for anyone who had Krate before it could update apps by itself
        AutoUpdateOffer()
        HomeTop(
            needs = board?.needs,
            checking = checking,
            onViewUpdates = nav.updates,
            onCheckAgain = viewModel::refreshFromNetwork,
            actions = NeedsActions(nav.app, slipViewModel::dismissFailure),
        )
        HomeShelf(board, starters, suggestions.enabled, nav)
        // one app worth a look; folds away when there's none, and brings no gap of its own
        // not while the starters are up: they're the same kind of nudge, and it could name one of them
        if (starters.isEmpty()) {
            HomeSuggestion(viewModel, nav.app, Modifier.padding(top = HOME_SECTION_GAP))
        }
        // last week, looked back on once a new one starts
        WeekInReviewCard(modifier = Modifier.padding(top = HOME_SECTION_GAP))
    }
}

@Composable
private fun KrateUpdatePrompt(
    announcement: KrateUpdateStatus.UpdateAvailable?,
    selfUpdateState: SelfUpdateState?,
    viewModel: HomeViewModel,
) {
    if (announcement == null) return
    KrateUpdateAnnouncementDialog(
        status = announcement,
        selfUpdateState = selfUpdateState,
        onUpdate = viewModel::installKrateUpdate,
        onDismiss = viewModel::dismissUpdateAnnouncement,
    )
}

// an announcement that folds away when put away, rather than vanishing; the store is told once the fold is under way
@Composable
private fun DismissibleAnnouncement(
    item: AnnouncementItem,
    onOpenApp: (String) -> Unit,
    onDismiss: (String) -> Unit,
) {
    var gone by remember { mutableStateOf(false) }
    // saved once, after the fold has had its moment, or at once if the screen goes first
    val saved = remember { BooleanArray(1) }
    val save =
        rememberUpdatedState {
            if (!saved[0]) {
                saved[0] = true
                onDismiss(item.announcement.id)
            }
        }
    val goneNow = rememberUpdatedState(gone)
    LaunchedEffect(gone) {
        if (gone) {
            delay(ANNOUNCEMENT_FOLD_MS)
            save.value()
        }
    }
    DisposableEffect(Unit) { onDispose { if (goneNow.value) save.value() } }
    FoldAway(visible = !gone, gap = HOME_SECTION_GAP) {
        AnnouncementCard(item = item, onOpenApp = onOpenApp, onDismiss = { gone = true })
    }
}

private const val ANNOUNCEMENT_FOLD_MS = 450L
