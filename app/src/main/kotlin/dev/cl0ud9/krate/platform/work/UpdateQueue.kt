package dev.cl0ud9.krate.platform.work

import dev.cl0ud9.krate.domain.model.AppProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class QueueOutcome(
    val app: AppProfile,
    val succeeded: Boolean,
    val reason: String? = null,
)

sealed interface QueueState {
    data object Idle : QueueState

    data class Running(
        val current: AppProfile,
        val position: Int,
        val total: Int,
        // ids of the apps still to come
        val waiting: Set<String>,
        // Stop was tapped; the install under way has to finish first
        val stopping: Boolean,
    ) : QueueState

    data class Done(
        val outcomes: List<QueueOutcome>,
        val stopped: Boolean,
    ) : QueueState
}

// how one part of an app's update went
sealed interface QueueStep {
    data class Downloaded(
        val filePath: String,
    ) : QueueStep

    data object Installed : QueueStep

    data class Failed(
        val reason: String,
    ) : QueueStep

    data object Cancelled : QueueStep
}

interface QueueSteps {
    // the app as it is now if it still has an update Krate can put on over it; null once it has been updated,
    // removed, or turned into one that needs a reinstall
    suspend fun stillWaiting(app: AppProfile): AppProfile?

    suspend fun download(app: AppProfile): QueueStep

    suspend fun install(
        app: AppProfile,
        filePath: String,
    ): QueueStep

    fun cancelDownload(appId: String)
}

interface QueueListener {
    fun started()

    // called with every queue that ran, then nothing more is under way
    fun finished(outcomes: List<QueueOutcome>)
}

// updates apps one after another, for "Update all" and for a single row's Update button alike. It lives as long as
// Krate does, so leaving the tab doesn't stop it
class UpdateQueue(
    private val steps: QueueSteps,
    private val scope: CoroutineScope,
    private val listener: QueueListener,
) {
    private val mutableState = MutableStateFlow<QueueState>(QueueState.Idle)
    val state: StateFlow<QueueState> = mutableState.asStateFlow()

    // all guarded by this
    private val waiting = ArrayDeque<AppProfile>()
    private val outcomes = mutableListOf<QueueOutcome>()
    private var current: AppProfile? = null
    private var running = false
    private var stopped = false
    private var downloading = false

    // adds apps to the end; ones already queued or under way are left alone
    @Synchronized
    fun enqueue(apps: List<AppProfile>) {
        val fresh =
            apps.distinctBy { it.id }.filter { app ->
                app.id != current?.id && waiting.none { it.id == app.id }
            }
        if (fresh.isEmpty()) return
        stopped = false
        if (!running) outcomes.clear()
        waiting.addAll(fresh)
        publish()
        if (!running) {
            running = true
            listener.started()
            scope.launch { drain() }
        }
    }

    // drops everything still to come and cancels a download; an install already with Android finishes
    fun stop() {
        val fetching =
            synchronized(this) {
                if (!running) return
                stopped = true
                waiting.clear()
                publish()
                current?.takeIf { downloading }
            }
        fetching?.let { steps.cancelDownload(it.id) }
    }

    @Synchronized
    fun dismissResult() {
        if (mutableState.value is QueueState.Done) mutableState.value = QueueState.Idle
    }

    private suspend fun drain() {
        while (true) {
            val app = next() ?: return
            val outcome = update(app)
            synchronized(this) {
                if (outcome != null) outcomes += outcome
                current = null
            }
        }
    }

    @Synchronized
    private fun next(): AppProfile? {
        current = waiting.removeFirstOrNull()
        if (current != null) {
            publish()
            return current
        }
        running = false
        val result = outcomes.toList()
        // one app that simply worked needs no summary: its row already showed it
        val quiet = result.isEmpty() || result.singleOrNull()?.succeeded == true
        mutableState.value = if (quiet) QueueState.Idle else QueueState.Done(result, stopped)
        listener.finished(result)
        return null
    }

    // null when there turned out to be nothing to do, or it was stopped before the install began
    private suspend fun update(app: AppProfile): QueueOutcome? =
        try {
            steps.stillWaiting(app)?.let { downloadAndInstall(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught", "SwallowedException") exception: Exception,
        ) {
            // one app going wrong must not strand the ones behind it
            QueueOutcome(app, succeeded = false, reason = "The update didn't finish. Try again.")
        }

    private suspend fun downloadAndInstall(app: AppProfile): QueueOutcome? =
        when (val download = fetch(app)) {
            is QueueStep.Failed -> QueueOutcome(app, succeeded = false, reason = download.reason)
            is QueueStep.Downloaded -> install(app, download.filePath)
            else -> null
        }

    private suspend fun fetch(app: AppProfile): QueueStep {
        // checked and marked together, so a Stop either prevents the download or cancels it
        val go = synchronized(this) { (!stopped).also { downloading = it } }
        if (!go) return QueueStep.Cancelled
        return try {
            steps.download(app)
        } finally {
            synchronized(this) { downloading = false }
        }
    }

    private suspend fun install(
        app: AppProfile,
        filePath: String,
    ): QueueOutcome? {
        // it may have been stopped, updated or uninstalled while the download ran
        val latest = (if (synchronized(this) { stopped }) null else steps.stillWaiting(app)) ?: return null
        return when (val result = steps.install(latest, filePath)) {
            is QueueStep.Failed -> QueueOutcome(latest, succeeded = false, reason = result.reason)
            QueueStep.Installed -> QueueOutcome(latest, succeeded = true)
            else -> null
        }
    }

    private fun publish() {
        val head = current ?: waiting.firstOrNull() ?: return
        val underWay = if (current != null) 1 else 0
        mutableState.value =
            QueueState.Running(
                current = head,
                position = outcomes.size + 1,
                total = outcomes.size + underWay + waiting.size,
                waiting = waiting.map { it.id }.filterNot { it == head.id }.toSet(),
                stopping = stopped,
            )
    }
}
