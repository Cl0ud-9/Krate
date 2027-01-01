package dev.cl0ud9.krate.ui.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cl0ud9.krate.platform.appContainer
import dev.cl0ud9.krate.platform.backup.AppBackups
import dev.cl0ud9.krate.platform.backup.SavedBackup
import dev.cl0ud9.krate.platform.packageinfo.PackageChanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

// what the backup screens need from disk and from Android, read off the main thread. Each starts from the last answer,
// so nothing flickers when a page or sheet comes back

// [read] is false until the first look is done, so "no backup" is never claimed before it's known
internal data class SavedBackupState(
    val read: Boolean,
    val backup: SavedBackup?,
)

private val lastRead = ConcurrentHashMap<String, SavedBackupState>()

@Composable
internal fun rememberSavedBackup(packageName: String): SavedBackupState {
    val context = LocalContext.current.applicationContext
    val changes by AppBackups.changes.collectAsStateWithLifecycle()
    val state by
        produceState(lastRead[packageName] ?: SavedBackupState(false, null), packageName, changes) {
            value = withContext(Dispatchers.IO) { SavedBackupState(true, AppBackups.read(context, packageName)) }
            lastRead[packageName] = value
        }
    return state
}

private val lastInstalled = ConcurrentHashMap<String, Boolean>()

// whether each of these apps is on the phone, looked at again on every return and whenever an app comes or goes. One
// that hasn't been looked at yet is missing, not "not installed"
@Composable
internal fun rememberInstalledAmong(packageNames: List<String>): Map<String, Boolean> {
    val context = LocalContext.current
    val reader = remember(context) { context.appContainer().installedPackageReader }
    var visits by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        visits++
        onPauseOrDispose { }
    }
    val changes = PackageChanges.version.intValue
    val installed by
        produceState<Map<String, Boolean>>(lastInstalled.toMap(), packageNames, visits, changes) {
            value = withContext(Dispatchers.IO) { packageNames.associateWith { reader.installedVersion(it) != null } }
            lastInstalled.putAll(value)
        }
    return installed
}
