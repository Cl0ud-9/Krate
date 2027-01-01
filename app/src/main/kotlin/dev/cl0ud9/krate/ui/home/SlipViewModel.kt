package dev.cl0ud9.krate.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.cl0ud9.krate.domain.model.ActivityEntry
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.isVisible
import dev.cl0ud9.krate.domain.repository.Baseline
import dev.cl0ud9.krate.platform.AppContainer
import dev.cl0ud9.krate.platform.workers.pendingUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STOP_TIMEOUT_MS = 5000L

// long enough for the tab slide to have taken Home out of sight, so what's new never changes while it can be seen
private const val SETTLE_MS = 700L

// everything under the header that comes from the phone, worked out together so it arrives on screen in one go
internal data class HomeBoard(
    val needs: Needs,
    val slip: Slip,
    val catalogCount: Int,
    val apps: List<AppTileItem>,
)

internal class SlipViewModel(
    private val container: AppContainer,
    private val phone: SlipPhone,
) : ViewModel() {
    private val look = MutableStateFlow<Look?>(null)
    private val rechecks = MutableStateFlow(0)
    private var inFront = false
    private var settling: Job? = null

    // read again on every refresh: a return to Home, or an app coming or going while it's open
    private val catalog = combine(container.catalogRepository.observeApps(), rechecks) { apps, _ -> apps }

    private val rules =
        combine(
            container.krateBaselineStore.observeBaselines(),
            container.autoUpdateStanding.global,
        ) { baselines, settings -> baselines to settings }

    // null until the phone has been read for the first time
    val board: StateFlow<HomeBoard?> =
        combine(
            catalog,
            container.activityLogRepository.observeRecent(),
            look.filterNotNull(),
            rules,
        ) { apps, entries, window, rule -> read(apps, entries, window, rule.first) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    init {
        viewModelScope.launch {
            val since = withContext(Dispatchers.IO) { phone.readSeen() }
            look.value = Look(since, if (inFront) System.currentTimeMillis() else Long.MAX_VALUE)
        }
    }

    private suspend fun read(
        apps: List<AppProfile>,
        entries: List<ActivityEntry>,
        window: Look,
        baselines: Map<String, Baseline>,
    ): HomeBoard {
        val hasToken = container.githubCredentialStore.getToken() != null
        val visible = apps.filter { it.isVisible(hasToken) }
        val appsById = visible.associateBy { it.id }
        val reader = container.installedPackageReader
        val pending = pendingUpdates(apps, reader, hasToken, baselines)
        val onPhone = visible.associate { it.id to reader.installedVersion(it.packageName) }
        val installed = visible.filter { onPhone[it.id] != null }
        val pendingIds = pending.mapTo(mutableSetOf()) { it.id }
        return HomeBoard(
            needs = needsOf(pending, phone.installingThemselves(apps, pending), entries, appsById),
            slip = fillSlip(planSlip(entries, window), appsById) { onPhone[it.id] },
            catalogCount = visible.size,
            apps = installed.map { AppTileItem(it, it.id in pendingIds) },
        )
    }

    // whether Home is what the person is looking at. Leaving it marks everything on the slip as seen
    fun setInFront(front: Boolean) {
        if (front == inFront) return
        inFront = front
        // back before the slide was over: what counted as new still does
        settling?.cancel()
        val now = System.currentTimeMillis()
        if (front) {
            look.update { it?.copy(until = now) }
        } else if (board.value != null) {
            // nothing was on screen to be seen before the first board
            phone.writeSeen(now)
            settling =
                viewModelScope.launch {
                    delay(SETTLE_MS)
                    look.value = Look(now)
                }
        }
    }

    fun refresh() {
        rechecks.update { it + 1 }
    }

    fun dismissFailure(appId: String) {
        viewModelScope.launch { container.activityLogRepository.clearFailures(appId) }
    }
}
