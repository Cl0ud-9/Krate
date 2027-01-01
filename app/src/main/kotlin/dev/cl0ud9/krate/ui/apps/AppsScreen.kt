package dev.cl0ud9.krate.ui.apps

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.domain.model.AppProfile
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
import dev.cl0ud9.krate.ui.util.RefreshOnResume
import dev.cl0ud9.krate.ui.util.StaggeredAppear
import dev.cl0ud9.krate.ui.util.krateViewModel
import dev.cl0ud9.krate.ui.util.plusBottom
import dev.cl0ud9.krate.ui.util.rememberDebouncedOnClick
import dev.cl0ud9.krate.ui.util.rememberListShownAt
import dev.cl0ud9.krate.voice.KrateMemory
import dev.cl0ud9.krate.voice.Moment
import dev.cl0ud9.krate.voice.refreshFailedLine
import dev.cl0ud9.krate.voice.rememberKrateLine

// the tab's one ViewModel, shared by its header and its content
@Composable
fun rememberAppsViewModel(): AppsViewModel =
    krateViewModel { container ->
        AppsViewModel(
            container.catalogRepository,
            container.installedPackageReader,
            container.githubCredentialStore,
            container.krateBaselineStore,
            container.updateQueue,
        )
    }

// the header line under "Apps"; blank while loading so the header keeps its height
@Composable
fun rememberAppsSubtitle(): String {
    val uiState by rememberAppsViewModel().uiState.collectAsStateWithLifecycle()
    return when (val state = uiState) {
        is AppsUiState.Loading -> ""
        is AppsUiState.Empty -> "Nothing on the shelves yet"
        is AppsUiState.Content -> {
            val installed = state.apps.count { it.packageName in state.installedPackageNames }
            if (installed ==
                state.apps.size
            ) {
                "All ${state.apps.size} installed"
            } else {
                "$installed of ${state.apps.size} installed"
            }
        }
    }
}

// curated application catalog, section 30 of the spec
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppsScreen(onAppClick: (String) -> Unit) {
    val viewModel = rememberAppsViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    RefreshOnResume(viewModel::refresh)

    Box(modifier = Modifier.fillMaxSize()) {
        // the catalog can go stale between visits (a new app added, a new version published), and this
        // is the primary list screen for it - refreshFromNetwork() re-fetches the shared manifest cache
        // rather than just re-checking local installed state, so every other screen sharing that cache
        // benefits too
        // the list, for the snackbar to turn to glass over
        val failures = remember { SnackbarHostState() }
        val pageGlass = rememberRefreshMessageGlass(failures)
        KratePullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = viewModel::refreshFromNetwork,
            modifier = Modifier.fillMaxSize().glassSource(pageGlass, MaterialTheme.colorScheme.background),
        ) {
            val queued by viewModel.queued.collectAsStateWithLifecycle()
            AppsContent(uiState, RowUpdates(queued, viewModel::update), onAppClick)
        }
        AccessibleRefresh(
            isRefreshing = isRefreshing,
            onRefresh = viewModel::refreshFromNetwork,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        val context = LocalContext.current
        RefreshFailureSnackbar(
            refreshFailed = viewModel.refreshFailed,
            message = {
                KrateMessage(
                    headline = refreshFailedLine(context),
                    detail = "Couldn't refresh the catalog, so this is what Krate saw last.",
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
private fun AppsContent(
    uiState: AppsUiState,
    updating: RowUpdates,
    onAppClick: (String) -> Unit,
) {
    AnimatedContent(
        targetState = uiState,
        // fades only between loading, empty and the list; a change inside the list updates in place, no flash
        contentKey = { it::class },
        label = "apps-content",
        transitionSpec = {
            fadeIn(animationSpec = tween(CONTENT_FADE_MS)) togetherWith
                fadeOut(animationSpec = tween(CONTENT_FADE_MS))
        },
    ) { state ->
        when (state) {
            is AppsUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = LocalNavBarClearance.current),
                    contentAlignment = Alignment.Center,
                ) {
                    PatientLoadingIndicator()
                }
            }

            is AppsUiState.Empty -> {
                EmptyState(
                    modifier = Modifier.padding(bottom = LocalNavBarClearance.current),
                    icon = rememberVectorPainter(Icons.Rounded.Apps),
                    title = rememberKrateLine(Moment.EMPTY_CATALOG),
                    subtitle = "Apps will appear here once the catalog is populated.",
                )
            }

            is AppsUiState.Content -> AppsList(state = state, updating = updating, onAppClick = onAppClick)
        }
    }
}

// what the rows need to offer their updates
private class RowUpdates(
    val queued: Set<String>,
    val onUpdate: (AppProfile) -> Unit,
)

// a screen reader can't pull the list down, so refreshing gets a button only it can find: nothing to see and no touches
// taken, lying in the blank space above the first row
@Composable
private fun AccessibleRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier.fillMaxWidth().height(LIST_PADDING).semantics {
                contentDescription = "Refresh apps"
                if (isRefreshing) stateDescription = "Refreshing"
                role = Role.Button
                onClick {
                    onRefresh()
                    true
                }
            },
    )
}

// the catalog's apps, alphabetical, each rising in once when the list first shows
@Composable
private fun AppsList(
    state: AppsUiState.Content,
    updating: RowUpdates,
    onAppClick: (String) -> Unit,
) {
    val listShownAt = rememberListShownAt()
    var adding by rememberSaveable { mutableStateOf(false) }
    val add = {
        adding = true
        KrateMemory.addHintDone = true
    }
    val filter = rememberNeedFilter(state.apps)
    val shownApps = filter.shown
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(LIST_PADDING).plusBottom(LocalNavBarClearance.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (filter.canSearch) item(key = "search") { AppSearchField(filter, Modifier.animateItem()) }

        if (filter.needs.isNotEmpty()) item(key = "need-chips") { NeedChips(filter, Modifier.animateItem()) }

        // until the header's "+" has been found: a way to get an app that isn't here
        if (!KrateMemory.addHintDone) {
            item(key = "add-hint") {
                AddAppHint(
                    onOpen = add,
                    onDismiss = { KrateMemory.addHintDone = true },
                    modifier = Modifier.animateItem(),
                )
            }
        }

        itemsIndexed(shownApps, key = { _, app -> app.id }) { index, app ->
            StaggeredAppear(index = index, listShownAt = listShownAt, modifier = Modifier.animateItem()) {
                AppsRow(app, state, updating, onAppClick)
            }
        }
        if (shownApps.isEmpty() && filter.query.isNotBlank()) {
            item(key = "no-match") { NoMatch(filter.query.trim(), onAdd = add, modifier = Modifier.animateItem()) }
        }
    }
    // the tab stays loaded when another comes in front, so its sheet steps aside with it
    if (adding && LocalTabInFront.current) AddAppFlow(onOpenApp = onAppClick, onDone = { adding = false })
}

@Composable
private fun AppsRow(
    app: AppProfile,
    state: AppsUiState.Content,
    updating: RowUpdates,
    onAppClick: (String) -> Unit,
) {
    // a fast double-tap could otherwise reach the nav controller twice before the first navigate() call's
    // recomposition landed, pushing App Details onto the back stack twice
    val open = rememberDebouncedOnClick(onClick = { onAppClick(app.id) })
    val waiting = state.updates[app.id]
    AppListItem(
        app = app,
        installed = app.packageName in state.installedPackageNames,
        onClick = open,
        place = "apps",
        row =
            rowUpdateFor(
                update = waiting?.update,
                packageName = app.packageName,
                queued = app.id in updating.queued,
                onUpdate = { waiting?.let { updating.onUpdate(it.app) } },
                onOpenPage = open,
            ),
    )
}

// a search that found nothing, with the way to bring the app in yourself right under it
@Composable
private fun NoMatch(
    query: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
        Text(
            text = "Nothing matches \"$query\". Try another word, or add it with a link.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onAdd) { Text("Add app") }
    }
}

private val LIST_PADDING = 16.dp
private const val CONTENT_FADE_MS = 220
