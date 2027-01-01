package dev.cl0ud9.krate.platform.work

import dev.cl0ud9.krate.data.downloads.ArtifactDownloader
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.DownloadStatus
import dev.cl0ud9.krate.domain.model.InstallStatus
import dev.cl0ud9.krate.domain.model.WaitingForUserStep
import dev.cl0ud9.krate.domain.model.latestArtifact
import dev.cl0ud9.krate.domain.repository.CatalogRepository
import dev.cl0ud9.krate.domain.repository.KrateBaselineStore
import dev.cl0ud9.krate.domain.repository.buildKey
import dev.cl0ud9.krate.platform.packageinfo.InstalledPackageReader
import dev.cl0ud9.krate.platform.workers.pendingUpdates
import dev.cl0ud9.krate.ui.details.canInstallInPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

// the queue's steps done through AppWork, so a queued app shows its progress on its row and its page, can't be
// installed twice at once, and is recorded like any other install
class AppWorkSteps(
    private val work: AppWork,
    private val downloader: ArtifactDownloader,
    private val installed: InstalledPackageReader,
    private val baselines: KrateBaselineStore,
    private val catalog: CatalogRepository,
) : QueueSteps {
    override suspend fun stillWaiting(app: AppProfile): AppProfile? =
        withContext(Dispatchers.IO) {
            if (beingRemoved(app.id)) return@withContext null
            val listed = catalog.observeApps().first().find { it.id == app.id } ?: app
            val recorded = baselines.observeBaselines().first()
            // it was visible when it was queued, so a private app isn't filtered out here
            pendingUpdates(listOf(listed), installed, hasGitHubToken = true, recorded)
                .firstOrNull()
                ?.takeIf { canInstallInPlace(it, installed.installedVersion(it.packageName), it.latestArtifact) }
        }

    override suspend fun download(app: AppProfile): QueueStep {
        val artifact = app.latestArtifact ?: return QueueStep.Failed("There's no build to download.")
        val ready = withContext(Dispatchers.IO) { downloader.existingReadyFile(app, artifact) }
        return if (ready != null) QueueStep.Downloaded(ready) else fetch(app, artifact)
    }

    private suspend fun fetch(
        app: AppProfile,
        artifact: ArtifactInfo,
    ): QueueStep {
        // a version picked on its page may be on its way down, and that one mustn't go on in this one's place
        val other = work.downloading(app.id) && work.current(app.id).artifact?.buildKey != artifact.buildKey
        val job =
            (if (other) null else work.download(app, artifact, installAfter = false, queued = true))
                ?: return QueueStep.Failed(BUSY)
        return try {
            when (val end = job.await()) {
                is DownloadStatus.ReadyToInstall -> QueueStep.Downloaded(end.filePath)
                is DownloadStatus.Failed -> QueueStep.Failed(end.reason)
                else -> QueueStep.Cancelled
            }
        } catch (
            @Suppress("SwallowedException") cancelled: CancellationException,
        ) {
            // the download was cancelled, not the queue
            currentCoroutineContext().ensureActive()
            QueueStep.Cancelled
        }
    }

    override suspend fun install(
        app: AppProfile,
        filePath: String,
    ): QueueStep {
        val job =
            work.install(app, File(filePath), app.latestArtifact, fromScratch = false)
                ?: return QueueStep.Failed(BUSY)
        return when (val end = job.await()) {
            InstallStatus.Success -> QueueStep.Installed
            is InstallStatus.Failed -> QueueStep.Failed(end.reason)
            else -> QueueStep.Failed("The install didn't finish.")
        }
    }

    override fun cancelDownload(appId: String) = work.cancelDownload(appId)

    private fun beingRemoved(appId: String): Boolean {
        val install = work.current(appId).install
        return install == InstallStatus.Uninstalling ||
            (install is InstallStatus.WaitingForUser && install.step == WaitingForUserStep.UNINSTALL_CONFIRM)
    }

    private companion object {
        const val BUSY = "Krate is already working on it. Try again in a moment."
    }
}
