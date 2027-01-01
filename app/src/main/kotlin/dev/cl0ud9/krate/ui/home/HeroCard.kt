package dev.cl0ud9.krate.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.ui.components.BusyButtonContent
import dev.cl0ud9.krate.ui.navigation.LocalLiquidGlass
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.navigation.heroGlow
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.voice.KrateMemory
import dev.cl0ud9.krate.voice.Moment
import dev.cl0ud9.krate.voice.rememberCaughtUpLine
import dev.cl0ud9.krate.voice.rememberKrateLine

private val HERO_MARK_SIZE = 72.dp
private const val HERO_MARK_WASH = 0.16f

// where things stand, under the headline; [needs] is null until the phone has been read
internal fun heroLine(needs: Needs?): String {
    if (needs == null) return "Looking at your apps."
    val ready = needs.needOk
    val automatic = needs.automatic
    return when {
        ready > 0 && automatic > 0 -> "$ready ready to install, $automatic more on the way by itself."
        ready == 1 -> "1 update is ready to install."
        ready > 1 -> "$ready updates are ready to install."
        automatic == 1 -> "1 update will install by itself."
        automatic > 1 -> "$automatic updates will install by themselves."
        else -> "Every installed app is on its latest version."
    }
}

// the card's container, text and icon colours: filled with its state's colour, or with glass on the tab header's
// glowing panel, keeping that colour in the icon and button
@Composable
private fun heroColors(upToDate: Boolean): Triple<Color, Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when {
        LocalLiquidGlass.current ->
            Triple(colors.surfaceContainer, colors.onSurface, if (upToDate) colors.primary else colors.tertiary)
        upToDate -> Triple(colors.primaryContainer, colors.onPrimaryContainer, colors.onPrimaryContainer)
        else -> Triple(colors.tertiaryContainer, colors.onTertiaryContainer, colors.onTertiaryContainer)
    }
}

@Composable
private fun heroButtonColors(upToDate: Boolean): ButtonColors {
    val colors = MaterialTheme.colorScheme
    return when {
        LocalLiquidGlass.current && upToDate -> ButtonDefaults.buttonColors(colors.primary, colors.onPrimary)
        LocalLiquidGlass.current -> ButtonDefaults.buttonColors(colors.tertiary, colors.onTertiary)
        upToDate -> ButtonDefaults.buttonColors(colors.onPrimaryContainer, colors.primaryContainer)
        else -> ButtonDefaults.buttonColors(colors.onTertiaryContainer, colors.tertiaryContainer)
    }
}

// the state's mark, large, on a scalloped shape to the right of the words
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeroMark(
    upToDate: Boolean,
    tint: Color,
) {
    Box(
        modifier =
            Modifier
                .size(HERO_MARK_SIZE)
                .background(tint.copy(alpha = HERO_MARK_WASH), MaterialShapes.Cookie12Sided.toShape()),
        contentAlignment = Alignment.Center,
    ) {
        val mark = if (upToDate) R.drawable.ic_check_circle_rounded else R.drawable.ic_system_update_alt_rounded
        Icon(painterResource(mark), contentDescription = null, tint = tint, modifier = Modifier.size(36.dp))
    }
}

// "am I up to date, and what should I do about it". With updates waiting the whole card opens them; caught up, only the
// button looks again, so a stray tap never starts a refresh
@Composable
internal fun StatusHeroCard(
    needs: Needs?,
    checking: Boolean,
    onViewUpdates: () -> Unit,
    onCheckAgain: () -> Unit,
) {
    val pending = needs?.pending
    val upToDate = pending == null || pending == 0
    val busy = checking || needs == null
    // how long you've been all caught up, for the odd streak line
    LaunchedEffect(pending, busy) {
        if (!busy && pending != null) KrateMemory.notePending(pending, System.currentTimeMillis())
    }
    val (container, content, icon) = heroColors(upToDate)
    val action = if (upToDate) onCheckAgain else onViewUpdates
    val tap = if (upToDate) Modifier else Modifier.homeTappable(ShapeCache.rounded28, onViewUpdates)
    Card(
        modifier = Modifier.fillMaxWidth().then(tap).glassRim(ShapeCache.rounded28),
        shape = ShapeCache.rounded28,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heroGlow().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text =
                        when {
                            needs == null -> "Checking..."
                            upToDate -> rememberCaughtUpLine()
                            else -> rememberKrateLine(Moment.UPDATES_WAITING)
                        },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(text = heroLine(needs), style = MaterialTheme.typography.bodyMedium)
                // stays enabled while checking (a second tap is ignored) so the button never flashes dimmed
                Button(
                    onClick = { if (!busy) action() },
                    colors = heroButtonColors(upToDate),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    BusyButtonContent(
                        busy = busy,
                        text = if (upToDate) "Check again" else "View updates",
                        icon =
                            if (upToDate) R.drawable.ic_refresh_rounded else R.drawable.ic_arrow_forward_rounded,
                    )
                }
            }
            HeroMark(upToDate, icon)
        }
    }
}
