package dev.cl0ud9.krate.ui.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val HEADING_HEIGHT = 40.dp

// the title over a part of Home, with its one action at the end
@Composable
internal fun SectionHeading(
    title: String,
    action: String?,
    onAction: () -> Unit,
) {
    // one height with or without an action, so every title has the same room round it
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = HEADING_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            // without the usual 48dp around it, which is taller than the heading
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}
