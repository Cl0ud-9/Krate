package dev.cl0ud9.krate.platform.work

import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SupportStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateQueueTest {
    private class FakeSteps : QueueSteps {
        val downloads = mutableMapOf<String, CompletableDeferred<QueueStep>>()
        val installs = mutableMapOf<String, CompletableDeferred<QueueStep>>()
        val gone = mutableSetOf<String>()
        val cancelled = mutableListOf<String>()

        fun downloading(id: String) = downloads.getOrPut(id) { CompletableDeferred() }

        fun installing(id: String) = installs.getOrPut(id) { CompletableDeferred() }

        override suspend fun stillWaiting(app: AppProfile) = app.takeUnless { it.id in gone }

        override suspend fun download(app: AppProfile) = downloading(app.id).await()

        override suspend fun install(
            app: AppProfile,
            filePath: String,
        ) = installing(app.id).await()

        override fun cancelDownload(appId: String) {
            cancelled += appId
            downloading(appId).complete(QueueStep.Cancelled)
        }
    }

    private class FakeListener : QueueListener {
        var starts = 0
        val finished = mutableListOf<List<QueueOutcome>>()

        override fun started() {
            starts++
        }

        override fun finished(outcomes: List<QueueOutcome>) {
            finished += outcomes
        }
    }

    private val steps = FakeSteps()
    private val listener = FakeListener()

    // runs each step as soon as its gate opens, so every assertion sees the queue at rest
    private val queue = UpdateQueue(steps, CoroutineScope(Dispatchers.Unconfined), listener)

    private fun app(id: String) =
        AppProfile(
            id = id,
            displayName = id,
            packageName = "pkg.$id",
            supportStatus = SupportStatus.SUPPORTED,
            installationMode = InstallationMode.UPDATE,
            dependencyIds = emptyList(),
            releaseNotes = null,
            enabled = true,
            artifacts = emptyList(),
        )

    private fun finish(id: String) {
        steps.downloading(id).complete(QueueStep.Downloaded("/tmp/$id.apk"))
        steps.installing(id).complete(QueueStep.Installed)
    }

    private val running get() = queue.state.value as QueueState.Running

    @Test
    fun `apps go one at a time, in the order given`() {
        queue.enqueue(listOf(app("a"), app("b")))

        assertEquals("a", running.current.id)
        assertEquals(1, running.position)
        assertEquals(2, running.total)
        assertEquals(setOf("b"), running.waiting)
        assertEquals(setOf("a"), steps.downloads.keys)

        finish("a")

        assertEquals("b", running.current.id)
        assertEquals(2, running.position)
        assertTrue(running.waiting.isEmpty())

        finish("b")

        val done = queue.state.value as QueueState.Done
        assertEquals(listOf("a", "b"), done.outcomes.map { it.app.id })
        assertTrue(done.outcomes.all { it.succeeded })
        assertEquals(1, listener.starts)
        assertEquals(1, listener.finished.size)
    }

    @Test
    fun `one app that simply works leaves no summary behind`() {
        queue.enqueue(listOf(app("a")))
        finish("a")

        assertEquals(QueueState.Idle, queue.state.value)
        assertEquals(1, listener.finished.single().size)
    }

    @Test
    fun `a failure is reported and the rest carry on`() {
        queue.enqueue(listOf(app("a"), app("b")))
        steps.downloading("a").complete(QueueStep.Failed("No connection."))
        finish("b")

        val done = queue.state.value as QueueState.Done
        assertEquals("No connection.", done.outcomes.first().reason)
        assertTrue(done.outcomes.last().succeeded)
    }

    @Test
    fun `a step that throws counts as a failure rather than stranding the queue`() {
        queue.enqueue(listOf(app("a"), app("b")))
        steps.downloading("a").completeExceptionally(IllegalStateException("boom"))
        finish("b")

        val done = queue.state.value as QueueState.Done
        assertEquals(listOf(false, true), done.outcomes.map { it.succeeded })
    }

    @Test
    fun `adding the same app again changes nothing, adding another lengthens the queue`() {
        queue.enqueue(listOf(app("a")))
        queue.enqueue(listOf(app("a")))
        assertEquals(1, running.total)

        queue.enqueue(listOf(app("b"), app("b")))
        assertEquals(2, running.total)
        assertEquals(setOf("b"), running.waiting)
        assertEquals(1, listener.starts)
    }

    @Test
    fun `an app updated or removed before its turn is passed over`() {
        queue.enqueue(listOf(app("a"), app("b"), app("c")))
        steps.gone += "b"
        finish("a")
        finish("c")

        val done = queue.state.value as QueueState.Done
        assertEquals(listOf("a", "c"), done.outcomes.map { it.app.id })
        assertTrue("b" !in steps.downloads.keys)
    }

    @Test
    fun `an app removed while it downloaded is not installed`() {
        queue.enqueue(listOf(app("a")))
        steps.gone += "a"
        steps.downloading("a").complete(QueueStep.Downloaded("/tmp/a.apk"))

        assertTrue(steps.installs.isEmpty())
        assertEquals(QueueState.Idle, queue.state.value)
    }

    @Test
    fun `stop during a download cancels it and drops the rest`() {
        queue.enqueue(listOf(app("a"), app("b")))
        queue.stop()

        assertEquals(listOf("a"), steps.cancelled)
        assertEquals(QueueState.Idle, queue.state.value)
        assertTrue("b" !in steps.downloads.keys)
        assertTrue(steps.installs.isEmpty())
    }

    @Test
    fun `stop during an install lets it finish and starts nothing else`() {
        queue.enqueue(listOf(app("a"), app("b"), app("c")))
        finish("a")
        steps.downloading("b").complete(QueueStep.Downloaded("/tmp/b.apk"))

        queue.stop()

        assertTrue(running.stopping)
        assertTrue(running.waiting.isEmpty())
        assertTrue(steps.cancelled.isEmpty())

        steps.installing("b").complete(QueueStep.Installed)

        val done = queue.state.value as QueueState.Done
        assertTrue(done.stopped)
        assertEquals(listOf("a", "b"), done.outcomes.map { it.app.id })
        assertTrue("c" !in steps.downloads.keys)
    }

    @Test
    fun `a new run after a summary starts fresh`() {
        queue.enqueue(listOf(app("a"), app("b")))
        finish("a")
        finish("b")
        queue.enqueue(listOf(app("c"), app("d")))

        assertEquals(1, running.position)
        assertEquals(2, running.total)
    }

    @Test
    fun `dismiss clears the summary only`() {
        queue.enqueue(listOf(app("a"), app("b")))
        queue.dismissResult()
        assertEquals("a", running.current.id)

        finish("a")
        finish("b")
        queue.dismissResult()
        assertEquals(QueueState.Idle, queue.state.value)
    }
}
