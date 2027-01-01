package dev.cl0ud9.krate.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import dev.cl0ud9.krate.ui.navigation.rememberGlassRimBorder
import dev.cl0ud9.krate.ui.theme.ShapeCache

// every menu: the same surface and corner as the blocks in a dialog or sheet, with the glass rim while glass is on
@Composable
fun KrateDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = ShapeCache.rounded16,
        containerColor = modalBlockColor,
        border = rememberGlassRimBorder(),
        content = content,
    )
}
