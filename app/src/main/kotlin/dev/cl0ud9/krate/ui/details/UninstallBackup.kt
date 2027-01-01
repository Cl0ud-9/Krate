package dev.cl0ud9.krate.ui.details

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.cl0ud9.krate.domain.model.AutoBackup
import dev.cl0ud9.krate.platform.backup.AppBackups
import dev.cl0ud9.krate.platform.backup.AutoBackupRunner
import dev.cl0ud9.krate.platform.backup.AutoBackupState
import dev.cl0ud9.krate.platform.backup.BackupMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// uninstalling an app Krate can back up: a question first, then, if a backup was asked for, the uninstall only once
// that backup is really saved

// where that stands
internal sealed interface UninstallStep {
    data object Idle : UninstallStep

    data object Asking : UninstallStep

    data object BackingUp : UninstallStep

    data class BackupFailed(
        val reason: String,
    ) : UninstallStep

    // the app's settings are all at their defaults: there's no copy, so going ahead is asked again
    data object NothingToBackUp : UninstallStep

    // Krate started downloading or installing the app meanwhile
    data object Blocked : UninstallStep

    // chosen, and safe to go: Android's own question comes next
    data object Ready : UninstallStep
}

internal const val BACKUP_CUT_OFF = "The backup was cut off before it finished."
internal const val BACKUP_NOT_SAVED = "Krate couldn't save the backup on this phone."
private const val HELPER_BUSY = "Krate is busy with another job. Try again in a moment."
private const val HELPER_SILENT =
    "Krate's backup helper isn't responding. Switch it off and on again in Android's accessibility settings."

// files can be stamped a little coarser than the clock reads
private const val STAMP_SLACK_MS = 2_000L

// whether what's on disk is the backup just asked for, not an older one left from before
internal fun savedSince(
    savedAtMillis: Long?,
    startedAtMillis: Long,
): Boolean = savedAtMillis != null && savedAtMillis >= startedAtMillis - STAMP_SLACK_MS

// what the end of the backup means for the uninstall waiting on it: only a finished, saved backup of this app lets
// it through
internal fun stepAfterBackup(
    end: AutoBackupState,
    packageName: String,
    saved: Boolean,
): UninstallStep =
    when {
        end is AutoBackupState.Failed && end.packageName == packageName && end.mode == BackupMode.SAVE ->
            UninstallStep.BackupFailed(end.reason)
        end !is AutoBackupState.Done || end.packageName != packageName || end.mode != BackupMode.SAVE ->
            UninstallStep.BackupFailed(BACKUP_CUT_OFF)
        end.nothingToSave -> UninstallStep.NothingToBackUp
        saved -> UninstallStep.Ready
        else -> UninstallStep.BackupFailed(BACKUP_NOT_SAVED)
    }

// the backup helper, as the flow needs it
internal interface BackupHelper {
    val state: StateFlow<AutoBackupState>

    fun save(
        packageName: String,
        spec: AutoBackup,
    ): Boolean

    suspend fun savedAtMillis(packageName: String): Long?

    fun cancel()

    fun acknowledge()
}

internal class UninstallBackupFlow(
    private val helper: BackupHelper,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutableStep = MutableStateFlow<UninstallStep>(UninstallStep.Idle)
    val step: StateFlow<UninstallStep> = mutableStep.asStateFlow()

    private var waiting: Job? = null

    fun ask() {
        if (step.value == UninstallStep.Idle) mutableStep.value = UninstallStep.Asking
    }

    fun backUp(
        packageName: String,
        spec: AutoBackup,
    ) {
        val asked = step.value == UninstallStep.Asking || step.value is UninstallStep.BackupFailed
        if (!asked) return
        val startedAt = now()
        if (!helper.save(packageName, spec)) {
            val busy = helper.state.value is AutoBackupState.Running
            mutableStep.value = UninstallStep.BackupFailed(if (busy) HELPER_BUSY else HELPER_SILENT)
            return
        }
        mutableStep.value = UninstallStep.BackingUp
        waiting =
            scope.launch {
                val end = helper.state.first { it !is AutoBackupState.Running }
                val saved = savedSince(helper.savedAtMillis(packageName), startedAt)
                mutableStep.value = stepAfterBackup(end, packageName, saved)
                if (end is AutoBackupState.Done) helper.acknowledge()
            }
    }

    // the person's own word to go ahead with no new backup
    fun skip() {
        val current = step.value
        if (current != UninstallStep.Idle && current != UninstallStep.BackingUp) mutableStep.value = UninstallStep.Ready
    }

    // true exactly once, when the uninstall should start now
    fun takeReady(busy: Boolean): Boolean {
        if (step.value != UninstallStep.Ready) return false
        mutableStep.value = if (busy) UninstallStep.Blocked else UninstallStep.Idle
        return !busy
    }

    // called off; a backup under way is stopped with it
    fun dismiss() {
        waiting?.cancel()
        if (step.value == UninstallStep.BackingUp) helper.cancel()
        mutableStep.value = UninstallStep.Idle
    }
}

private class PhoneBackupHelper(
    private val context: Context,
) : BackupHelper {
    override val state = AutoBackupRunner.state

    override fun save(
        packageName: String,
        spec: AutoBackup,
    ) = AutoBackupRunner.save(packageName, spec)

    override suspend fun savedAtMillis(packageName: String) =
        withContext(Dispatchers.IO) { AppBackups.read(context, packageName)?.savedAtMillis }

    override fun cancel() = AutoBackupRunner.cancel()

    override fun acknowledge() = AutoBackupRunner.acknowledge()
}

// held for as long as the page is: it outlives a rotation, and leaving the page drops the uninstall that was waiting
internal class UninstallBackupViewModel(
    context: Context,
) : ViewModel() {
    val flow = UninstallBackupFlow(PhoneBackupHelper(context), viewModelScope)
}
