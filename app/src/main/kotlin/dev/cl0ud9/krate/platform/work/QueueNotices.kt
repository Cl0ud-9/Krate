package dev.cl0ud9.krate.platform.work

import android.content.Context
import dev.cl0ud9.krate.data.downloads.DownloadProgressNotifier
import dev.cl0ud9.krate.platform.workers.UpdateNotifier

// what the queue says outside the app: a notification that keeps it going in the background, then how it went
class QueueNotices(
    private val context: Context,
    private val progress: DownloadProgressNotifier,
) : QueueListener {
    override fun started() = progress.onUpdateAllStarted()

    override fun finished(outcomes: List<QueueOutcome>) {
        progress.onUpdateAllFinished()
        if (outcomes.isEmpty()) return
        val succeeded = outcomes.count { it.succeeded }
        // posts nothing while Krate is on screen, where the Updates tab says it
        UpdateNotifier.notifyUpdateAllResult(context, succeeded, outcomes.size - succeeded)
    }
}
