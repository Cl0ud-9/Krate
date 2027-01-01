package dev.cl0ud9.krate.ui.details

import dev.cl0ud9.krate.domain.model.AutoBackup
import dev.cl0ud9.krate.platform.backup.AutoBackupState
import dev.cl0ud9.krate.platform.backup.BackupMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PACKAGE = "com.example.app"
private const val STARTED = 100_000L

class UninstallBackupTest {
    private val spec = AutoBackup(emptyList(), "Close", "Import")

    private class Helper : BackupHelper {
        override val state = MutableStateFlow<AutoBackupState>(AutoBackupState.Idle)
        var answers = true
        var savedAt: Long? = null
        var cancels = 0

        override fun save(
            packageName: String,
            spec: AutoBackup,
        ): Boolean {
            if (answers) state.value = AutoBackupState.Running(packageName, BackupMode.SAVE)
            return answers
        }

        override suspend fun savedAtMillis(packageName: String) = savedAt

        override fun cancel() {
            cancels++
        }

        override fun acknowledge() {
            state.value = AutoBackupState.Idle
        }

        fun done(nothingToSave: Boolean = false) {
            state.value = AutoBackupState.Done(PACKAGE, BackupMode.SAVE, nothingToSave = nothingToSave)
        }

        fun fail(reason: String) {
            state.value = AutoBackupState.Failed(PACKAGE, BackupMode.SAVE, reason)
        }
    }

    private val helper = Helper()
    private val flow = UninstallBackupFlow(helper, CoroutineScope(Dispatchers.Unconfined), now = { STARTED })

    private fun startBackup() {
        flow.ask()
        flow.backUp(PACKAGE, spec)
    }

    @Test
    fun `a saved backup lets the uninstall go, once`() {
        startBackup()
        assertEquals(UninstallStep.BackingUp, flow.step.value)
        assertFalse(flow.takeReady(busy = false))

        helper.savedAt = STARTED + 50
        helper.done()

        assertEquals(UninstallStep.Ready, flow.step.value)
        assertTrue(flow.takeReady(busy = false))
        assertFalse(flow.takeReady(busy = false))
    }

    @Test
    fun `a finished job whose backup isn't on disk doesn't uninstall`() {
        startBackup()
        helper.savedAt = STARTED - 60_000
        helper.done()

        assertEquals(UninstallStep.BackupFailed(BACKUP_NOT_SAVED), flow.step.value)
        assertFalse(flow.takeReady(busy = false))
    }

    @Test
    fun `a failed backup offers another go, which can succeed`() {
        startBackup()
        helper.fail("Couldn't find the button.")
        assertEquals(UninstallStep.BackupFailed("Couldn't find the button."), flow.step.value)

        flow.backUp(PACKAGE, spec)
        helper.savedAt = STARTED
        helper.done()

        assertEquals(UninstallStep.Ready, flow.step.value)
    }

    @Test
    fun `a helper that goes away mid-way doesn't uninstall`() {
        startBackup()
        helper.savedAt = STARTED
        helper.state.value = AutoBackupState.Idle

        assertEquals(UninstallStep.BackupFailed(BACKUP_CUT_OFF), flow.step.value)
    }

    @Test
    fun `nothing to back up is asked about again`() {
        startBackup()
        helper.done(nothingToSave = true)

        assertEquals(UninstallStep.NothingToBackUp, flow.step.value)
        flow.skip()
        assertTrue(flow.takeReady(busy = false))
    }

    @Test
    fun `a helper that won't start is a failure, not an uninstall`() {
        helper.answers = false
        startBackup()

        assertTrue(flow.step.value is UninstallStep.BackupFailed)
        assertFalse(flow.takeReady(busy = false))
    }

    @Test
    fun `stopping the backup stops the job and nothing is uninstalled, even if it then saves`() {
        startBackup()
        flow.dismiss()
        helper.savedAt = STARTED
        helper.done()

        assertEquals(1, helper.cancels)
        assertEquals(UninstallStep.Idle, flow.step.value)
    }

    @Test
    fun `skip does nothing while a backup runs or when nothing was asked`() {
        flow.skip()
        assertEquals(UninstallStep.Idle, flow.step.value)

        startBackup()
        flow.skip()
        assertEquals(UninstallStep.BackingUp, flow.step.value)
    }

    @Test
    fun `an app Krate got busy with isn't uninstalled`() {
        flow.ask()
        flow.skip()

        assertFalse(flow.takeReady(busy = true))
        assertEquals(UninstallStep.Blocked, flow.step.value)
    }

    @Test
    fun `another app's or another kind of job never counts`() {
        val others =
            listOf(
                AutoBackupState.Done("com.example.other", BackupMode.SAVE),
                AutoBackupState.Done(PACKAGE, BackupMode.RESTORE),
                AutoBackupState.Failed("com.example.other", BackupMode.SAVE, "No."),
            )

        others.forEach {
            assertEquals(UninstallStep.BackupFailed(BACKUP_CUT_OFF), stepAfterBackup(it, PACKAGE, saved = true))
        }
    }

    @Test
    fun `only a file written since the backup started counts`() {
        assertFalse(savedSince(null, STARTED))
        assertFalse(savedSince(STARTED - 10_000, STARTED))
        assertTrue(savedSince(STARTED - 500, STARTED))
    }
}
