package dev.cl0ud9.krate.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.domain.model.ActivityAction
import dev.cl0ud9.krate.domain.model.ActivityEntry
import dev.cl0ud9.krate.ui.components.AppIconAvatar
import dev.cl0ud9.krate.ui.navigation.SharedIconOrigin
import dev.cl0ud9.krate.ui.navigation.sharedAppIcon
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.ui.util.formatRelativeTime

private const val SLIP_PLACE = "slip"

// one app on the slip; tapping it opens its page, or for one that has left the Krate, the page saying so
@Composable
internal fun SlipRow(
    item: SlipItem,
    nowMillis: Long,
    onOpenApp: (String) -> Unit,
) {
    val entry = item.entry
    val app = item.app
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .homeTappable(ShapeCache.rounded14) {
                    // a gone app's page has no icon to fly to
                    if (app != null) SharedIconOrigin.tapped(entry.appId, SLIP_PLACE)
                    onOpenApp(entry.appId)
                }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIconAvatar(
            app = app ?: goneApp(entry),
            size = 44.dp,
            modifier = if (app != null) Modifier.sharedAppIcon(app.id, SLIP_PLACE) else Modifier,
        )
        SlipWords(item, nowMillis, Modifier.weight(1f))
    }
}

@Composable
private fun SlipWords(
    item: SlipItem,
    nowMillis: Long,
    modifier: Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = item.entry.appName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${slipLabel(item.entry)} · ${formatRelativeTime(item.entry.timestampMillis, nowMillis)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // two short ones read as a list; one alone needs no dot and may wrap
        val listed = item.notes.size > 1
        item.notes.forEach { note ->
            Text(
                text = if (listed) "\u2022 $note" else note,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (listed) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

// the version that arrived, or for an entry from before versions were noted, what happened
private fun slipLabel(entry: ActivityEntry): String =
    when (entry.action) {
        ActivityAction.UNINSTALLED -> "Uninstalled"
        ActivityAction.INSTALLED -> entry.versionName ?: "Installed"
        else -> entry.versionName ?: "Updated"
    }
