package dev.cl0ud9.krate.ui.updates

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.platform.autoupdate.autoUpdatesSupported
import dev.cl0ud9.krate.platform.work.QueueState
import dev.cl0ud9.krate.ui.components.KrateLinearProgress
import dev.cl0ud9.krate.ui.components.SectionHeader
import dev.cl0ud9.krate.ui.components.fadeThrough
import dev.cl0ud9.krate.ui.components.rememberAppWork
import dev.cl0ud9.krate.ui.components.workLine
import dev.cl0ud9.krate.ui.components.workProgress
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.navigation.heroGlow
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.voice.Moment
import dev.cl0ud9.krate.voice.rememberKrateLeadIn

// how many of the waiting updates Krate can put on itself, and how many would erase data first
data class UpdateCounts(
    val inPlace: Int,
    val needReinstall: Int,
)

class UpdateAllActions(
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    val onDismissResult: () -> Unit,
)

// section 23 + 42.21 of the spec: Update All as its own card above the pending list, with a running
// status while it works and a result summary when it's done - not a silent all-or-nothing batch
@Composable
fun UpdateAllBar(
    state: QueueState,
    counts: UpdateCounts,
    actions: UpdateAllActions,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().glassRim(ShapeCache.rounded16),
        shape = ShapeCache.rounded16,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heroGlow().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // fades through start, run and result while the card eases to its new height; a step ticking over
            // within the run updates in place
            AnimatedContent(
                targetState = state,
                contentKey = { it::class },
                transitionSpec = fadeThrough(),
                contentAlignment = Alignment.TopStart,
                label = "update-all",
            ) { shown ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (shown) {
                        is QueueState.Idle -> IdleContent(counts, actions.onStart)
                        is QueueState.Running -> RunningContent(shown, actions.onStop)
                        is QueueState.Done -> DoneContent(shown, actions.onDismissResult)
                    }
                }
            }
        }
    }
}

@Composable
private fun IdleContent(
    counts: UpdateCounts,
    onStart: () -> Unit,
) {
    SectionHeader(
        title = "Update all",
        icon = painterResource(R.drawable.ic_system_update_alt_rounded),
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    )
    Text(
        text = updateAllExplanation(counts, autoUpdatesSupported),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (counts.inPlace > 0) {
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
            Text(if (counts.inPlace > 1) "Update all (${counts.inPlace})" else "Update")
        }
    }
}

// says what the button will do, and which updates it leaves alone and why
internal fun updateAllExplanation(
    counts: UpdateCounts,
    installsWithoutAsking: Boolean,
): String {
    val left = counts.needReinstall
    val others = if (left == 1) "1 app needs" else "$left apps need"
    val does =
        when {
            counts.inPlace == 0 -> null
            counts.inPlace == 1 -> "Downloads and installs the pending update."
            // Android 12 and newer let apps Krate installed update without a prompt
            installsWithoutAsking ->
                "Updates each app in turn, dependencies first. Apps Krate installed update without asking; " +
                    "Android asks you to confirm the rest."
            else -> "Updates each app in turn, dependencies first. Android asks you to confirm each one."
        }
    return when {
        does == null -> {
            val these = if (left == 1) "This one needs" else "These need"
            "$these a reinstall, which erases its data. Open the app's page to do it."
        }
        left == 0 -> does
        else -> "$does $others a reinstall that erases data, so it's left for you."
    }
}

@Composable
private fun RunningContent(
    state: QueueState.Running,
    onStop: () -> Unit,
) {
    SectionHeader(
        title = "Updating",
        icon = painterResource(R.drawable.ic_system_update_alt_rounded),
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    )
    Text(
        text = "${state.position} of ${state.total}: ${state.current.displayName}",
        style = MaterialTheme.typography.bodyMedium,
    )
    val work = rememberAppWork(state.current.id)
    Text(
        text = if (state.stopping) "Stopping after this one..." else workLine(work) ?: "Getting ready...",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // a real share while it downloads, the usual endless bar while it's checked and installed
    KrateLinearProgress(progress = workProgress(work)?.takeIf { it >= 0f })
    TextButton(onClick = onStop, enabled = !state.stopping) {
        Text("Stop")
    }
}

@Composable
private fun DoneContent(
    state: QueueState.Done,
    onDismissResult: () -> Unit,
) {
    val succeeded = state.outcomes.count { it.succeeded }
    val failed = state.outcomes.size - succeeded

    val statusIconRes = if (failed == 0) R.drawable.ic_check_circle_rounded else R.drawable.ic_error_rounded
    SectionHeader(
        title = "Update all",
        icon = painterResource(statusIconRes),
        containerColor =
            if (failed == 0) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            },
        contentColor =
            if (failed == 0) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
    )
    val moment =
        when {
            failed == 0 -> Moment.INSTALLED
            succeeded == 0 -> Moment.INSTALL_FAILED
            else -> Moment.PARTLY_INSTALLED
        }
    val fact =
        when {
            state.stopped -> "Stopped. $succeeded updated, $failed failed."
            failed == 0 -> "All $succeeded app${if (succeeded == 1) "" else "s"} updated."
            else -> "$succeeded updated, $failed failed."
        }
    Text(
        text = rememberKrateLeadIn(moment, fact, key = "$succeeded/$failed"),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (failed > 0) {
        state.outcomes.filter { !it.succeeded }.forEach { outcome ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    painterResource(R.drawable.ic_error_rounded),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.height(14.dp),
                )
                Text(
                    text = "${outcome.app.displayName}: ${outcome.reason ?: "failed"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    TextButton(onClick = onDismissResult) {
        Text("Dismiss")
    }
}
