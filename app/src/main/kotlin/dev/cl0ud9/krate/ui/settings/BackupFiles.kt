package dev.cl0ud9.krate.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.platform.backup.AppBackups
import dev.cl0ud9.krate.platform.backup.BACKUP_FILE_TYPE
import dev.cl0ud9.krate.platform.backup.BackupLoadPlan
import dev.cl0ud9.krate.platform.backup.SavedBackup
import dev.cl0ud9.krate.platform.backup.backupFileName
import dev.cl0ud9.krate.platform.backup.encodeBackupFile
import dev.cl0ud9.krate.platform.backup.planBackupLoad
import dev.cl0ud9.krate.platform.backup.readBackupDocument
import dev.cl0ud9.krate.platform.backup.removeBackupDocument
import dev.cl0ud9.krate.platform.backup.writeBackupDocument
import dev.cl0ud9.krate.ui.components.KrateDialog
import dev.cl0ud9.krate.ui.components.KrateDialogHeader
import dev.cl0ud9.krate.ui.details.relativeTime
import dev.cl0ud9.krate.ui.util.krateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// what a save or load came to, shown until it's dismissed
internal data class BackupNotice(
    val title: String,
    val body: String,
)

// a loaded file waiting for a yes before it replaces the backup Krate has
internal data class PendingLoad(
    val packageName: String,
    val appName: String,
    val plan: BackupLoadPlan.Confirm,
)

internal data class BackupFilesState(
    // the app whose file is being read or written
    val working: String? = null,
    val pending: PendingLoad? = null,
    val notice: BackupNotice? = null,
)

// saving backups to files and loading them back, off the main thread; it carries on through a rotation
internal class BackupFilesViewModel(
    private val context: Context,
) : ViewModel() {
    private val mutableState = MutableStateFlow(BackupFilesState())
    val state: StateFlow<BackupFilesState> = mutableState.asStateFlow()

    fun save(
        uri: Uri,
        packageName: String,
        appName: String,
    ) {
        work(packageName) {
            val backup = AppBackups.read(context, packageName)
            if (backup == null) {
                removeBackupDocument(context, uri)
                say("Nothing to save", "There's no backup of $appName any more.")
            } else if (writeBackupDocument(context, uri, encodeBackupFile(packageName, appName, backup))) {
                say(
                    "Saved to a file",
                    "It can hold account details from $appName's settings, so keep it somewhere private.",
                )
            } else {
                say("Couldn't save the file", "Your backup is still in Krate. Try saving it somewhere else.")
            }
        }
    }

    fun load(
        uri: Uri,
        packageName: String,
        appName: String,
    ) {
        work(packageName) {
            val reading = readBackupDocument(context, uri, packageName)
            when (val plan = planBackupLoad(reading, AppBackups.read(context, packageName), appName)) {
                is BackupLoadPlan.Save -> keep(packageName, appName, plan.backup)
                is BackupLoadPlan.Confirm ->
                    mutableState.update { it.copy(pending = PendingLoad(packageName, appName, plan)) }
                BackupLoadPlan.AlreadyThere -> say("Already here", "Krate already has this backup of $appName.")
                is BackupLoadPlan.Refuse -> say("Couldn't load that file", plan.reason)
            }
        }
    }

    fun replace() {
        val pending = state.value.pending ?: return
        mutableState.update { it.copy(pending = null) }
        work(pending.packageName) { keep(pending.packageName, pending.appName, pending.plan.backup) }
    }

    fun keepCurrent() = mutableState.update { it.copy(pending = null) }

    fun dismissNotice() = mutableState.update { it.copy(notice = null) }

    fun noPicker() = say("No file picker", "This phone has no app Krate can use to pick a file.")

    private fun keep(
        packageName: String,
        appName: String,
        backup: SavedBackup,
    ) {
        if (AppBackups.save(context, packageName, backup.text, backup.savedAtMillis)) {
            say(
                "Backup loaded",
                "Krate has $appName's settings. To put them into the app, open its page, then Keep your settings, " +
                    "then Restore.",
            )
        } else {
            say("Couldn't load that file", "Krate couldn't save it on this phone. Free some space and try again.")
        }
    }

    private fun say(
        title: String,
        body: String,
    ) = mutableState.update { it.copy(notice = BackupNotice(title, body)) }

    private fun work(
        packageName: String,
        block: () -> Unit,
    ) {
        mutableState.update { it.copy(working = packageName) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } finally {
                mutableState.update { it.copy(working = null) }
            }
        }
    }
}

internal class BackupFilePickers(
    val working: String?,
    val save: (AppProfile) -> Unit,
    val load: (AppProfile) -> Unit,
)

// the two system pickers and what follows them. Held by the page rather than by a row, with the app they're for saved:
// if Android drops Krate while a picker is open, the page comes back and the answer still finds its app
@Composable
internal fun rememberBackupFilePickers(): BackupFilePickers {
    val context = LocalContext.current.applicationContext
    val model = krateViewModel { BackupFilesViewModel(context) }
    var packageName by rememberSaveable { mutableStateOf("") }
    var appName by rememberSaveable { mutableStateOf("") }
    val create =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_FILE_TYPE)) { uri ->
            if (uri != null && packageName.isNotEmpty()) model.save(uri, packageName, appName)
        }
    val open =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && packageName.isNotEmpty()) model.load(uri, packageName, appName)
        }
    val state by model.state.collectAsStateWithLifecycle()
    BackupFileDialogs(state, model)

    fun pick(
        app: AppProfile,
        launch: () -> Unit,
    ) {
        packageName = app.packageName
        appName = app.displayName
        runCatching(launch).onFailure { model.noPicker() }
    }
    return BackupFilePickers(
        working = state.working,
        save = { app -> pick(app) { create.launch(backupFileName(app.displayName)) } },
        load = { app -> pick(app) { open.launch(arrayOf(BACKUP_FILE_TYPE, "text/plain", "*/*")) } },
    )
}

@Composable
private fun BackupFileDialogs(
    state: BackupFilesState,
    model: BackupFilesViewModel,
) {
    val icon = rememberVectorPainter(Icons.Rounded.SettingsBackupRestore)
    state.pending?.let { pending ->
        KrateDialog(
            header =
                KrateDialogHeader(
                    tag = "Load from file",
                    icon = icon,
                    title = "Replace ${pending.appName}'s backup?",
                    body =
                        "Krate's backup is from ${relativeTime(pending.plan.replacing.savedAtMillis)}, the file's " +
                            "from ${relativeTime(pending.plan.backup.savedAtMillis)}. The one Krate has is gone " +
                            "once replaced.",
                ),
            onDismissRequest = model::keepCurrent,
            footer = {
                TextButton(onClick = model::keepCurrent) { Text("Keep current") }
                Button(onClick = model::replace) { Text("Replace") }
            },
        )
    }
    state.notice?.let { notice ->
        KrateDialog(
            header = KrateDialogHeader(tag = "Backups", icon = icon, title = notice.title, body = notice.body),
            onDismissRequest = model::dismissNotice,
            footer = { Button(onClick = model::dismissNotice) { Text("OK") } },
        )
    }
}
