package dev.cl0ud9.krate.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.theme.ShapeCache

// catalog, installed and waiting counts in one slim strip, each still a way in
@Composable
internal fun StatStrip(
    counts: Triple<Int, Int, Int>,
    onOpenApps: () -> Unit,
    onOpenUpdates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().glassRim(ShapeCache.rounded20),
        shape = ShapeCache.rounded20,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            val cell = Modifier.weight(1f)
            StatCell(counts.first, "apps", cell, onOpenApps)
            StatCell(counts.second, "installed", cell, onOpenApps)
            StatCell(counts.third, if (counts.third == 1) "update" else "updates", cell, onOpenUpdates)
        }
    }
}

// the number beside its word, or above it at large text sizes, where one line would cut the word off
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatCell(
    count: Int,
    label: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    FlowRow(
        modifier = modifier.homeTappable(ShapeCache.rounded16, onClick).padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
