package dev.cl0ud9.krate.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.cl0ud9.krate.ui.components.FoldAway
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.voice.Moment
import dev.cl0ud9.krate.voice.rememberKrateLeadIn

private const val DIVIDER_ALPHA = 0.5f

// the same gap all round between a pressed row and the card's edge, so its corners run parallel to the card's
private val ROW_INSET = 6.dp

// what Krate last brought: the latest few in view, the newest with what changed in it, and the rest behind "Show more"
@Composable
internal fun RecentUpdates(
    slip: Slip,
    onOpenApp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // the ages are counted again on every return, since an unchanged card would otherwise keep its old ones
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(slip) {
        now = System.currentTimeMillis()
        onPauseOrDispose { }
    }
    var open by rememberSaveable { mutableStateOf(false) }
    val more =
        if (slip.older.isEmpty()) {
            null
        } else if (open) {
            "Show less"
        } else {
            "Show more"
        }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeading(
            title = if (slip.arrivedWhileAway) "Updated while you were away" else "Recently updated",
            action = more,
            onAction = { open = !open },
        )
        Card(
            modifier = Modifier.fillMaxWidth().glassRim(ShapeCache.rounded20),
            shape = ShapeCache.rounded20,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(modifier = Modifier.padding(ROW_INSET)) {
                // an update landing while Home is open grows the card instead of jumping
                Column(modifier = Modifier.animateContentSize()) {
                    if (slip.rows.isEmpty()) NothingToList(nothingEver = slip.older.isEmpty())
                    slip.rows.forEach { item -> key(item.entry.appId) { SlipRow(item, now, onOpenApp) } }
                }
                OlderUpdates(open, slip.older, now, onOpenApp)
            }
        }
    }
}

@Composable
private fun NothingToList(nothingEver: Boolean) {
    val fact = if (nothingEver) "Nothing has been updated yet." else "Nothing Krate updated is still installed."
    Text(
        // the playful line only fits a card that has never had anything on it
        text = if (nothingEver) rememberKrateLeadIn(Moment.NOTHING_UNPACKED, fact) else fact,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
    )
}

@Composable
private fun OlderUpdates(
    open: Boolean,
    items: List<SlipItem>,
    nowMillis: Long,
    onOpenApp: (String) -> Unit,
) {
    FoldAway(visible = open && items.isNotEmpty()) {
        Column {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA),
            )
            items.forEach { item -> key(item.entry.appId) { SlipRow(item, nowMillis, onOpenApp) } }
        }
    }
}
