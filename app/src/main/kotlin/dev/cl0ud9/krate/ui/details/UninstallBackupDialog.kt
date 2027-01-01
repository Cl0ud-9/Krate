package dev.cl0ud9.krate.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import dev.cl0ud9.krate.ui.components.KrateDialog
import dev.cl0ud9.krate.ui.components.KrateDialogHeader
import dev.cl0ud9.krate.ui.util.krateViewModel

// what the Uninstall button does: an app Krate can back up is asked about first, the rest go straight to Android
@Composable
internal fun rememberUninstallGuard(
    state: AppDetailsUiState,
    onUninstall: () -> Unit,
): () -> Unit {
    val context = LocalContext.current.applicationContext
    val flow = krateViewModel { UninstallBackupViewModel(context) }.flow
    val step by flow.step.collectAsStateWithLifecycle()
    val latest by rememberUpdatedState(state)
    val uninstall by rememberUpdatedState(onUninstall)
    val spec = state.app.guide?.autoBackup

    // removed some other way meanwhile: nothing left to ask about
    val gone = state.installed == null
    LaunchedEffect(gone) { if (gone) flow.dismiss() }

    // Android's dialog needs this page in front; after a backup that's a moment after Krate comes back
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(step) {
        if (step == UninstallStep.Ready) {
            lifecycle.withResumed { if (flow.takeReady(busy = installBusy(latest))) uninstall() }
        }
    }

    val showing = step != UninstallStep.Idle && step != UninstallStep.Ready
    if (showing && !gone && spec != null) {
        UninstallBackupDialog(state.app.displayName, step, flow) { flow.backUp(state.app.packageName, spec) }
    }
    return { if (latest.app.guide?.autoBackup != null && latest.installed != null) flow.ask() else uninstall() }
}

@Composable
private fun UninstallBackupDialog(
    name: String,
    step: UninstallStep,
    flow: UninstallBackupFlow,
    onBackUp: () -> Unit,
) {
    val helperOn = rememberAutoBackupOn()
    val offersBackup = step == UninstallStep.Asking || step is UninstallStep.BackupFailed
    val (title, body) = uninstallWords(step, name, helperOn)
    KrateDialog(
        header =
            KrateDialogHeader(
                tag = "Uninstall",
                icon = rememberVectorPainter(Icons.Rounded.SettingsBackupRestore),
                title = title,
                body = body,
            ),
        // a tap outside doesn't stop a backup half way; Stop does
        onDismissRequest = { if (step != UninstallStep.BackingUp) flow.dismiss() },
        detail =
            if (offersBackup && !helperOn) {
                { HelperNeeded() }
            } else {
                null
            },
        footer = { UninstallChoices(step, flow, onBackUp.takeIf { helperOn }) },
    )
}

// the way to switch the helper on, without leaving the question. It scrolls, so the help for a greyed out switch can't
// push the choices off a small screen
@Composable
private fun HelperNeeded() {
    Column(
        modifier = Modifier.heightIn(max = HELPER_MAX_HEIGHT).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TurnOnAutoBackup(
            what =
                "To back up first, turn on Krate's backup helper. It needs Android's accessibility access, and only " +
                    "uses it while it works.",
        )
    }
}

private val HELPER_MAX_HEIGHT = 200.dp

// [onBackUp] is null while the helper is off
@Composable
private fun UninstallChoices(
    step: UninstallStep,
    flow: UninstallBackupFlow,
    onBackUp: (() -> Unit)?,
) {
    when (step) {
        UninstallStep.BackingUp -> TextButton(onClick = flow::dismiss) { Text("Stop") }
        UninstallStep.Blocked -> Button(onClick = flow::dismiss) { Text("OK") }
        UninstallStep.NothingToBackUp -> {
            TextButton(onClick = flow::dismiss) { Text("Cancel") }
            Button(onClick = flow::skip) { Text("Uninstall") }
        }
        UninstallStep.Asking, is UninstallStep.BackupFailed -> {
            TextButton(onClick = flow::dismiss) { Text("Cancel") }
            TextButton(onClick = flow::skip) { Text("Uninstall without backup") }
            if (onBackUp != null) {
                Button(onClick = onBackUp) {
                    Text(if (step is UninstallStep.BackupFailed) "Try again" else "Back up and uninstall")
                }
            }
        }
        UninstallStep.Idle, UninstallStep.Ready -> Unit
    }
}

// the dialog's title and words for each step
private fun uninstallWords(
    step: UninstallStep,
    name: String,
    helperOn: Boolean,
): Pair<String, String> =
    when (step) {
        UninstallStep.BackingUp ->
            "Backing up" to "Krate is going through $name's backup screen, and uninstalls it once the copy is saved."
        is UninstallStep.BackupFailed ->
            "The backup didn't finish" to "${step.reason} Nothing has been uninstalled."
        UninstallStep.NothingToBackUp ->
            "Nothing to back up" to
                "$name's settings are all at their defaults, so there's no copy to make. It's still installed."
        UninstallStep.Blocked ->
            "Not right now" to "Krate is downloading or installing $name. Uninstall it once that's done."
        else ->
            "Back up first?" to
                "Uninstalling erases $name's data on this phone, settings included. Krate can save a copy of its " +
                if (helperOn) "settings first." else "settings first, once its helper is on."
    }
