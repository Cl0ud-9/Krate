package dev.cl0ud9.krate.ui.updates

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.platform.work.QueueState
import dev.cl0ud9.krate.platform.workers.UpdateNoticeClearing
import dev.cl0ud9.krate.platform.workers.noteUpdatesSeen
import dev.cl0ud9.krate.ui.components.AppListItem
import dev.cl0ud9.krate.ui.components.EmptyState
import dev.cl0ud9.krate.ui.components.KrateMessage
import dev.cl0ud9.krate.ui.components.KratePullToRefreshBox
import dev.cl0ud9.krate.ui.components.LocalNavBarClearance
import dev.cl0ud9.krate.ui.components.PatientLoadingIndicator
import dev.cl0ud9.krate.ui.components.RefreshFailureSnackbar
import dev.cl0ud9.krate.ui.components.rememberRefreshMessageGlass
import dev.cl0ud9.krate.ui.components.rowUpdateFor
import dev.cl0ud9.krate.ui.navigation.LocalTabInFront
import dev.cl0ud9.krate.ui.navigation.glassSource
import dev.cl0ud9.krate.ui.util.ClearNoticesOnResume
import dev.cl0ud9.krate.ui.util.RefreshOnResume
import dev.cl0ud9.krate.ui.util.StaggeredAppear
import dev.cl0ud9.krate.ui.util.krateViewModel
import dev.cl0ud9.krate.ui.util.plusBottom
import dev.cl0ud9.krate.ui.util.rememberDebouncedOnClick
import dev.cl0ud9.krate.ui.util.rememberListShownAt
import dev.cl0ud9.krate.voice.refreshFailedLine
import dev.cl0ud9.krate.voice.rememberCaughtUpLine

// the tab's one ViewModel, shared by its header and its content
@Composable
fun rememberUpdatesViewModel(): UpdatesViewModel =
    krateViewModel { container ->
        UpdatesViewModel(
            container.catalogRepository,
            container.installedPackageReader,
            container.updateQueue,
            container.githubCredentialStore,
            container.krateBaselineStore,
        )
    }

// the header line under "Updates"; blank while loading so the header keeps its height
@Composable
fun rememberUpdatesSubtitle(): String {
    val uiState by rememberUpdatesViewModel().uiState.collectAsStateWithLifecycle()
    return when (val state = uiState) {
        is UpdatesUiState.Loading -> ""
        is UpdatesUiState.UpToDate -> "Everything is up to date"
        is UpdatesUiState.Content ->
            if (state.apps.size ==
                1
            ) {
                "1 update waiting"
            } else {
                "${state.apps.size} updates waiting"
            }
    }
}

// pending updates with individual actions plus Update All, section 30 + 23/42.21 of the spec
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdatesScreen(onAppClick: (String) -> Unit) {
    val viewModel = rememberUpdatesViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val updateAllState by viewModel.updateAllState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    RefreshOnResume(viewModel::refresh)
    // these notifications all point here: with the screen in front they have nothing left to say
    ClearNoticesOnResume(UpdateNoticeClearing::clearUpdateNotices)

    // Update All can take a while across several apps - if the user backgrounds the app partway
    // through, this is the one place a notification adds real value instead of just repeating
    // feedback already visible on screen (see UpdateNotifier.notifyUpdateAllResult)
    val context = LocalContext.current
    // what's listed here has been seen, so the background check doesn't announce it again after they leave
    val waiting = (uiState as? UpdatesUiState.Content)?.apps
    val listed = remember(waiting) { waiting?.map { it.app } }
    // only while it's in front: the page is loaded behind the other tabs too
    val front = LocalTabInFront.current
    LaunchedEffect(listed, front) { if (front) listed?.let { noteUpdatesSeen(context, it) } }

    Box(modifier = Modifier.fillMaxSize()) {
        // pending updates are the most time-sensitive data in the app - a stale manifest here
        // directly means a missed update, so this is the highest-value place for pull-to-refresh
        // the list, for the snackbar to turn to glass over
        val failures = remember { SnackbarHostState() }
        val pageGlass = rememberRefreshMessageGlass(failures)
        KratePullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = viewModel::refreshFromNetwork,
            modifier = Modifier.fillMaxSize().glassSource(pageGlass, MaterialTheme.colorScheme.background),
        ) {
            // the last row leaving must not take the Update all result with it, so the list stays until it's dismissed
            val summaryLeft = uiState is UpdatesUiState.UpToDate && updateAllState !is QueueState.Idle
            UpdatesContent(
                uiState = if (summaryLeft) UpdatesUiState.Content(emptyList()) else uiState,
                updateAllState = updateAllState,
                viewModel = viewModel,
                onAppClick = onAppClick,
            )
        }
        val context = LocalContext.current
        RefreshFailureSnackbar(
            refreshFailed = viewModel.refreshFailed,
            message = {
                KrateMessage(
                    headline = refreshFailedLine(context),
                    detail = "Couldn't check for updates, so this is what Krate saw last.",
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdatesContent(
    uiState: UpdatesUiState,
    updateAllState: QueueState,
    viewModel: UpdatesViewModel,
    onAppClick: (String) -> Unit,
) {
    AnimatedContent(
        targetState = uiState,
        // fades only between loading, empty and the list; a change inside the list updates in place, no flash
        contentKey = { it::class },
        label = "updates-content",
        transitionSpec = {
            fadeIn(animationSpec = tween(CONTENT_FADE_MS)) togetherWith
                fadeOut(animationSpec = tween(CONTENT_FADE_MS))
        },
    ) { state ->
        when (state) {
            is UpdatesUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = LocalNavBarClearance.current),
                    contentAlignment = Alignment.Center,
                ) {
                    PatientLoadingIndicator()
                }
            }

            is UpdatesUiState.UpToDate -> {
                EmptyState(
                    modifier = Modifier.padding(bottom = LocalNavBarClearance.current),
                    icon = painterResource(R.drawable.ic_check_circle_rounded),
                    title = rememberCaughtUpLine(),
                    subtitle = "Every installed app is on its latest version.",
                )
            }

            is UpdatesUiState.Content -> {
                val listShownAt = rememberListShownAt()
                // Dismiss on an emptied list fades the whole list out: its card keeps showing the result meanwhile,
                // rather than turning into an Update button with nothing to update
                var lastResult by remember { mutableStateOf(updateAllState) }
                if (updateAllState !is QueueState.Idle) lastResult = updateAllState
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp).plusBottom(LocalNavBarClearance.current),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "update-all") {
                        UpdateAllBar(
                            state = if (state.apps.isEmpty()) lastResult else updateAllState,
                            counts = UpdateCounts(state.apps.count { it.inPlace }, state.apps.count { !it.inPlace }),
                            actions =
                                UpdateAllActions(
                                    onStart = rememberDebouncedOnClick(onClick = viewModel::startUpdateAll),
                                    onStop = viewModel::stopUpdates,
                                    onDismissResult = viewModel::dismissUpdateAllResult,
                                ),
                        )
                    }

                    itemsIndexed(state.apps, key = { _, waiting -> waiting.app.id }) { index, waitingApp ->
                        StaggeredAppear(index = index, listShownAt = listShownAt, modifier = Modifier.animateItem()) {
                            WaitingRow(waitingApp, updateAllState, viewModel::update, onAppClick)
                        }
                    }
                }
            }
        }
    }
}

// a row with its update on it: one tap updates it here, unless its page has something to say first
@Composable
private fun WaitingRow(
    waiting: WaitingApp,
    queue: QueueState,
    onUpdate: (AppProfile) -> Unit,
    onAppClick: (String) -> Unit,
) {
    val app = waiting.app
    val open = rememberDebouncedOnClick(onClick = { onAppClick(app.id) })
    AppListItem(
        app = app,
        installed = true,
        onClick = open,
        place = "updates",
        row =
            rowUpdateFor(
                update = waiting.update,
                packageName = app.packageName,
                queued = queue is QueueState.Running && app.id in queue.waiting,
                onUpdate = { onUpdate(app) },
                onOpenPage = open,
            ),
    )
}

private const val CONTENT_FADE_MS = 220
