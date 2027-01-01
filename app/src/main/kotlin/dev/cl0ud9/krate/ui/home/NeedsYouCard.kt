package dev.cl0ud9.krate.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.ui.components.AppIconAvatar
import dev.cl0ud9.krate.ui.components.FoldAway
import dev.cl0ud9.krate.ui.components.SectionHeader
import dev.cl0ud9.krate.ui.navigation.SharedIconOrigin
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.navigation.sharedAppIcon
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.ui.util.rememberLastNonNull

private const val NEEDS_PLACE = "needs"

internal class NeedsActions(
    val openApp: (String) -> Unit,
    val dismiss: (String) -> Unit,
)

// only there when something failed and waits on the person; updates waiting are the status card's to say
@Composable
internal fun NeedsYou(
    needs: Needs?,
    actions: NeedsActions,
    // space it leaves above it when shown, folded away with it
    gap: Dp,
) {
    val wanted = needs?.takeIf { it.failures.isNotEmpty() }
    // kept while the card folds away, so it doesn't go blank halfway
    val shown = rememberLastNonNull(wanted)
    FoldAway(visible = wanted != null) {
        shown?.let { NeedsCard(it, actions, Modifier.padding(top = gap)) }
    }
}

@Composable
private fun NeedsCard(
    needs: Needs,
    actions: NeedsActions,
    modifier: Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().glassRim(ShapeCache.rounded20),
        shape = ShapeCache.rounded20,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(
                title = "Needs you",
                icon = painterResource(R.drawable.ic_notifications_active_rounded),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            needs.failures.forEach { failure ->
                key(failure.entry.appId) { FailureRow(failure, actions) }
            }
        }
    }
}

// tapping it opens the app's page, where it can be tried again
@Composable
private fun FailureRow(
    failure: FailureItem,
    actions: NeedsActions,
) {
    val entry = failure.entry
    val app = failure.app
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .homeTappable(ShapeCache.rounded16) {
                    // a gone app's page has no icon to fly to
                    if (app != null) SharedIconOrigin.tapped(entry.appId, NEEDS_PLACE)
                    actions.openApp(entry.appId)
                }.padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIconAvatar(
            app = app ?: goneApp(entry),
            size = 40.dp,
            modifier = if (app != null) Modifier.sharedAppIcon(app.id, NEEDS_PLACE) else Modifier,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.appName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = failureReason(entry.detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { actions.dismiss(entry.appId) }) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "Dismiss ${entry.appName}",
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
