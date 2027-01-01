package dev.cl0ud9.krate.ui.updates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.cl0ud9.krate.data.auth.GitHubCredentialStore
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.repository.Baseline
import dev.cl0ud9.krate.domain.repository.CatalogRepository
import dev.cl0ud9.krate.domain.repository.KrateBaselineStore
import dev.cl0ud9.krate.domain.updateall.UpdateAllPlanner
import dev.cl0ud9.krate.platform.packageinfo.InstalledPackageReader
import dev.cl0ud9.krate.platform.work.QueueState
import dev.cl0ud9.krate.platform.work.UpdateQueue
import dev.cl0ud9.krate.platform.workers.pendingUpdates
import dev.cl0ud9.krate.ui.components.PendingUpdate
import dev.cl0ud9.krate.ui.components.pendingUpdateOf
import dev.cl0ud9.krate.ui.util.withMinimumDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// an app with an update waiting, and what its row says about it
data class WaitingApp(
    val app: AppProfile,
    val update: PendingUpdate?,
) {
    // one Krate can put on over what's there, without erasing anything
    val inPlace: Boolean get() = update?.block == null
}

sealed interface UpdatesUiState {
    data object Loading : UpdatesUiState

    data object UpToDate : UpdatesUiState

    data class Content(
        val apps: List<WaitingApp>,
    ) : UpdatesUiState
}

// apps whose installed version genuinely differs from the catalog's latest, section 13 + 42.19 of the spec.
// installed state is device-local, so a resume-triggered refresh() re-checks it after an install/uninstall
class UpdatesViewModel(
    private val catalogRepository: CatalogRepository,
    private val installedPackageReader: InstalledPackageReader,
    private val queue: UpdateQueue,
    private val githubCredentialStore: GitHubCredentialStore,
    private val krateBaselineStore: KrateBaselineStore,
) : ViewModel() {
    private val refreshTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val mutableIsRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = mutableIsRefreshing.asStateFlow()

    // one-shot: a failed pull-to-refresh used to just stop the spinner with zero feedback - see
    // AppsViewModel's identical field for why this doesn't mean the list itself ever goes empty
    private val mutableRefreshFailed = MutableSharedFlow<Unit>()
    val refreshFailed: SharedFlow<Unit> = mutableRefreshFailed.asSharedFlow()

    private val catalog: StateFlow<List<AppProfile>> =
        catalogRepository
            .observeApps()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    // toUiState() calls installedPackageReader.installedVersion() (a real PackageManager Binder
    // call) once per catalog app - flowOn(IO) keeps that off the main thread, same reasoning as
    // AppsViewModel's identical fix
    val uiState: StateFlow<UpdatesUiState> =
        combine(
            catalog,
            refreshTrigger.onStart { emit(Unit) },
            krateBaselineStore.observeBaselines(),
        ) { apps, _, baselines -> toUiState(apps, baselines) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UpdatesUiState.Loading)

    // the queue outlives this screen, so coming back finds it where it is
    val updateAllState: StateFlow<QueueState> = queue.state

    fun refresh() {
        refreshTrigger.tryEmit(Unit)
    }

    // pull-to-refresh: the one path that actually re-fetches the manifest over the network (see
    // RemoteCatalogRepository) - guarded so a second pull while one is already in flight is a no-op
    // rather than a duplicate request
    fun refreshFromNetwork() {
        if (mutableIsRefreshing.value) return
        viewModelScope.launch {
            mutableIsRefreshing.value = true
            val result = withMinimumDuration { runCatching { catalogRepository.refresh() } }
            mutableIsRefreshing.value = false
            if (result.isFailure) mutableRefreshFailed.emit(Unit)
        }
    }

    // section 23 + 42.21 of the spec: every pending update, dependencies first. Ones that would erase data are left
    // for their own page, where that's said before anything happens
    fun startUpdateAll() {
        val pending = (uiState.value as? UpdatesUiState.Content)?.apps ?: return
        queue.enqueue(UpdateAllPlanner.order(pending.filter { it.inPlace }.map { it.app }, catalog.value))
    }

    fun update(app: AppProfile) = queue.enqueue(listOf(app))

    fun stopUpdates() = queue.stop()

    fun dismissUpdateAllResult() = queue.dismissResult()

    private fun toUiState(
        apps: List<AppProfile>,
        baselines: Map<String, Baseline>,
    ): UpdatesUiState {
        val hasToken = githubCredentialStore.getToken() != null
        val pending = pendingUpdates(apps, installedPackageReader, hasToken, baselines)
        if (pending.isEmpty()) return UpdatesUiState.UpToDate
        val waiting =
            pending.map { app ->
                WaitingApp(app, pendingUpdateOf(app, installedPackageReader.installedVersion(app.packageName)))
            }
        return UpdatesUiState.Content(waiting)
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5000L
    }
}
