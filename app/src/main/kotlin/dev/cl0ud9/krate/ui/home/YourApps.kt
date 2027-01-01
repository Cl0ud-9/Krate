package dev.cl0ud9.krate.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.ui.components.AppIconAvatar
import dev.cl0ud9.krate.ui.navigation.SharedIconOrigin
import dev.cl0ud9.krate.ui.navigation.hiddenWhileIconsFly
import dev.cl0ud9.krate.ui.navigation.sharedAppIcon
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.ui.util.rememberLastNonNull

private val APP_TILE_SIZE = 60.dp

// "(ReVanced)" and "FOSS" tell builds apart in the catalog; under an icon they only push the name off the end
private val NAME_SUFFIX = Regex("""(\s*\([^)]*\)|\s+FOSS)$""")

internal fun tileName(displayName: String): String = displayName.replace(NAME_SUFFIX, "").ifBlank { displayName }

// an app on the phone, as its tile needs it
internal data class AppTileItem(
    val app: AppProfile,
    val hasUpdate: Boolean,
)

// folds away with the last app on the phone, its gap with it
@Composable
internal fun YourApps(
    tiles: List<AppTileItem>,
    onOpenApp: (String) -> Unit,
    onSeeAll: () -> Unit,
    gap: Dp,
) {
    // kept while the row folds away, so it doesn't go blank halfway
    val shown = rememberLastNonNull(tiles.takeIf { it.isNotEmpty() }).orEmpty()
    AnimatedVisibility(
        visible = tiles.isNotEmpty(),
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
        Box(modifier = Modifier.padding(top = gap)) {
            YourAppsRow(apps = shown, onOpenApp = onOpenApp, onSeeAll = onSeeAll)
        }
    }
}

// the apps on this phone, one tap from their pages; a dot marks the ones with an update waiting
@Composable
private fun YourAppsRow(
    apps: List<AppTileItem>,
    onOpenApp: (String) -> Unit,
    onSeeAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeading(title = "Your apps", action = "See all", onAction = onSeeAll)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // a newly installed app slides its neighbours along instead of shoving them in one frame
            items(apps, key = { it.app.id }) { item ->
                AppTile(item = item, onClick = { onOpenApp(item.app.id) }, modifier = Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun AppTile(
    item: AppTileItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .width(80.dp)
                .homeTappable(ShapeCache.rounded16) {
                    SharedIconOrigin.tapped(item.app.id, "home")
                    onClick()
                }.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            AppIconAvatar(app = item.app, size = APP_TILE_SIZE, modifier = Modifier.sharedAppIcon(item.app.id, "home"))
            if (item.hasUpdate) {
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-2).dp)
                            .hiddenWhileIconsFly()
                            .size(14.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape)
                            .padding(2.dp)
                            .background(MaterialTheme.colorScheme.tertiary, CircleShape),
                )
            }
        }
        Text(
            text = tileName(item.app.displayName),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
