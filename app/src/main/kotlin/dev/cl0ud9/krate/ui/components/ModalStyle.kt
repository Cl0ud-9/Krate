package dev.cl0ud9.krate.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// what dialogs, sheets and menus share, so each reads as the same piece: one surface, one corner, one title, and one
// shape for the blocks and cards inside

// dialogs and sheets. The same corner Material's own sheet has through Krate's theme
internal val ModalShape = RoundedCornerShape(32.dp)

// a block or card inside one
internal val ModalBlockShape = RoundedCornerShape(24.dp)

internal val modalColor: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow

internal val modalBlockColor: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh

@Composable
internal fun ModalTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text = text, modifier = modifier, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}
