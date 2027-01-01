package dev.cl0ud9.krate.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.DownloadStatus
import dev.cl0ud9.krate.domain.model.InstallStatus
import dev.cl0ud9.krate.platform.work.AppWorkState

// what a row with an update waiting can show and do
@Immutable
data class RowUpdate(
    val update: PendingUpdate,
    // in the queue, its turn still to come
    val queued: Boolean,
    val onUpdate: () -> Unit,
)

// the row's update, ready for a list: one tap updates it there, unless Play Protect stopped this app before, when its
// page's guide comes first
@Composable
internal fun rowUpdateFor(
    update: PendingUpdate?,
    packageName: String,
    queued: Boolean,
    onUpdate: () -> Unit,
    onOpenPage: () -> Unit,
): RowUpdate? {
    val context = LocalContext.current
    if (update == null) return null
    return RowUpdate(update, queued) {
        if (needsPlayProtectGuide(context, packageName)) onOpenPage() else onUpdate()
    }
}

internal enum class LineTone { PLAIN, UPDATE, PROBLEM }

internal data class IdleLine(
    val text: String,
    val tone: LineTone,
)

// the line under the name while nothing is under way: its turn, what went wrong, what's waiting, or the newest version
internal fun idleLine(
    latestVersion: String?,
    row: RowUpdate?,
    work: AppWorkState,
): IdleLine {
    val failedInstall = (work.install as? InstallStatus.Failed)?.takeUnless { it.userCancelled }
    return when {
        row?.queued == true -> IdleLine("Waiting its turn", LineTone.UPDATE)
        failedInstall != null -> IdleLine("Didn't install. Tap to see why.", LineTone.PROBLEM)
        work.download is DownloadStatus.Failed -> IdleLine("Didn't download. Tap to see why.", LineTone.PROBLEM)
        row != null -> {
            val erases = if (row.update.block != null) " · erases data" else ""
            IdleLine(versionStep(row.update) + erases, LineTone.UPDATE)
        }
        else -> IdleLine(latestVersion?.let { "Latest $it" } ?: "Not available yet", LineTone.PLAIN)
    }
}

private enum class RowAction { CHEVRON, UPDATE, REVIEW }

// the end of the row: an Update button while there's one to press, the arrow otherwise. An update that would erase
// data opens the app's page instead, where that's said first
@Composable
internal fun RowEnd(
    app: AppProfile,
    row: RowUpdate?,
    onReview: () -> Unit,
) {
    val work = rememberAppWork(app.id)
    val action =
        when {
            row == null || row.queued || workLine(work) != null -> RowAction.CHEVRON
            row.update.block != null -> RowAction.REVIEW
            else -> RowAction.UPDATE
        }
    AnimatedContent(
        targetState = action,
        transitionSpec = fadeThrough(),
        contentAlignment = Alignment.CenterEnd,
        label = "row-action",
    ) { shown ->
        if (shown == RowAction.CHEVRON) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val label = if (shown == RowAction.UPDATE) "Update" else "Review"
            FilledTonalButton(
                onClick = { if (shown == RowAction.UPDATE) row?.onUpdate?.invoke() else onReview() },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                // so a screen reader says which app it's for
                modifier = Modifier.semantics { contentDescription = "$label ${app.displayName}" },
            ) {
                Text(label)
            }
        }
    }
}
