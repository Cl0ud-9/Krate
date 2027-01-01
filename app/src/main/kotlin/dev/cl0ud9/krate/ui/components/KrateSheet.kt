package dev.cl0ud9.krate.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import dev.cl0ud9.krate.ui.navigation.LocalLiquidGlass
import dev.cl0ud9.krate.ui.navigation.glassRim

// every sheet sits on the bottom of the screen, so only its top corners are rounded
private val SheetShape = ModalShape.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize)

// for a sheet that opens all the way, with no half-height stop
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(): SheetState =
    rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))

// Krate's bottom sheet. With liquid glass on it gets the glass edge and stays below the status bar, still solid so
// its text stays crisp. With glass off it's Material's own sheet
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KrateSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberFullSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalLiquidGlass.current) {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            shape = SheetShape,
            containerColor = modalColor,
            content = content,
        )
        return
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        modifier = Modifier.belowStatusBar(),
        shape = SheetShape,
        containerColor = modalColor,
        // the handle and the bottom insets (navigation bar and keyboard) move inside, so the glass edge below wraps
        // exactly the sheet you see and the sheet still rises above the keyboard
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        // drawn on the sheet's own content, which moves with it: on the sheet's outer frame it traced a sheet-shaped
        // line from the top of the screen, since Material slides the sheet down inside that frame
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .glassRim(SheetShape, litFromTop = true)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        ) {
            BottomSheetDefaults.DragHandle(modifier = Modifier.align(Alignment.CenterHorizontally))
            content()
        }
    }
}

// the sheet never rises into the status bar or the camera cut-out: the room it has ends where they begin
@Composable
private fun Modifier.belowStatusBar(): Modifier {
    val topInset = WindowInsets.safeDrawing.getTop(LocalDensity.current)
    return layout { measurable, constraints ->
        val height = (constraints.maxHeight - topInset).coerceAtLeast(0)
        val placeable =
            measurable.measure(
                constraints.copy(minHeight = minOf(constraints.minHeight, height), maxHeight = height),
            )
        // lowered by the room kept at the top, so the sheet still ends at the bottom of the screen
        layout(placeable.width, placeable.height) { placeable.place(0, topInset) }
    }
}
