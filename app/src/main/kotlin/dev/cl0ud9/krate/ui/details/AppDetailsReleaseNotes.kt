package dev.cl0ud9.krate.ui.details

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.repository.Baseline
import dev.cl0ud9.krate.domain.repository.isNewerThan
import dev.cl0ud9.krate.ui.components.SectionHeader
import dev.cl0ud9.krate.ui.components.swapTransition
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.ui.util.formatMarkdownLite
import dev.cl0ud9.krate.ui.util.releaseNotesPreview
import dev.cl0ud9.krate.ui.util.unfoldedNotes
import java.text.DateFormat
import java.util.Date

private const val COLLAPSED_LINES = 6
private val CARD_PADDING = 16.dp
internal const val MISSING = "No release notes for this version."
private const val MISSING_WITH_LINK = "No notes here for this version."
internal const val NOTES_DIVIDER_ALPHA = 0.4f
private val ACTION_GAP_ABOVE = 10.dp
private val ACTION_GAP_BELOW = 10.dp
private val RELEASE_ASSET_URL = Regex("https://github\\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/[^/]+")

// every build between the installed one and the selected one when that's an update, otherwise just the selected one
internal fun releaseNotesBuilds(
    app: AppProfile,
    selected: ArtifactInfo?,
    installed: Baseline?,
): List<ArtifactInfo> {
    val chosen = selected ?: return emptyList()
    val newer =
        installed?.takeIf { chosen.isNewerThan(it, app.artifacts) }?.let { baseline ->
            app.artifacts
                .dropWhile { it != chosen }
                .takeWhile { it.isNewerThan(baseline, app.artifacts) }
                .filter { it == chosen || !it.withdrawn }
        }
    return newer?.ifEmpty { null } ?: listOf(chosen)
}

// release notes for the selected build, or for everything since the installed one; a few lines until expanded.
// The card fits its notes; whether they need "Show more" is worked out before the first draw, so the button never
// pops in a frame late and nudges what's below
@Composable
internal fun ReleaseNotesSection(
    app: AppProfile,
    builds: List<ArtifactInfo>,
    // the page's scroll, so it can travel up with the notes as they fold away
    scroll: ScrollState,
    onToggle: () -> Unit,
) {
    // stays as the person left it when another build is picked
    var expanded by remember(app.id) { mutableStateOf(false) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val truncated =
            rememberPreviewTruncated(
                builds.firstOrNull()?.let { notesFor(app, builds, it) },
                maxWidth - CARD_PADDING * 2,
            )
        val label =
            when {
                expanded && (truncated || builds.size > 1) -> "Show less"
                builds.size > 1 -> "Show all ${builds.size} versions"
                truncated -> "Show more"
                else -> null
            }
        NotesCard(app, builds, label, NotesFold(expanded, scroll), onToggle = {
            onToggle()
            expanded = !expanded
        })
    }
}

@Composable
private fun NotesCard(
    app: AppProfile,
    builds: List<ArtifactInfo>,
    label: String?,
    fold: NotesFold,
    onToggle: () -> Unit,
) {
    val missingPage = builds.firstOrNull()?.takeIf { notesFor(app, builds, it) == null }?.releasePageUrl()
    // where the card starts on screen, to know whether folding it away has to bring the page along
    val top = remember { floatArrayOf(0f) }
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .glassRim(ShapeCache.rounded16)
                .onGloballyPositioned { top[0] = it.positionInWindow().y },
        shape = ShapeCache.rounded16,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(start = CARD_PADDING, end = CARD_PADDING, top = CARD_PADDING)) {
            SectionHeader(
                title = if (builds.size > 1) "What's new since yours" else "Release notes",
                icon = rememberVectorPainter(Icons.Rounded.Description),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(modifier = Modifier.height(12.dp))
            FoldingNotes(app, builds, fold) { top[0] }
            // eases only when the button comes or goes; a changed wording just changes
            AnimatedContent(
                targetState = label to missingPage,
                contentKey = { (text, page) -> text == null && page == null },
                transitionSpec = swapTransition(),
                label = "release-notes-action",
            ) { (text, page) -> NotesActionSlot(label = text, releasePage = page, onToggle = onToggle) }
        }
    }
}

internal fun notesFor(
    app: AppProfile,
    builds: List<ArtifactInfo>,
    build: ArtifactInfo,
): String? = build.releaseNotes ?: app.releaseNotes.takeIf { build == builds.first() }

// the card's bottom-right action: the expand toggle, or a way to the notes on GitHub. A small pill with even room
// above and below it, so it neither crowds the last line nor leaves a tall empty strip
@Composable
private fun NotesActionSlot(
    label: String?,
    releasePage: String?,
    onToggle: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val text = label ?: releasePage?.let { "See the release on GitHub" }
    if (text == null) {
        Spacer(modifier = Modifier.height(CARD_PADDING))
        return
    }
    // the pill keeps its size; without the 48dp reserved around it, the card gives that room to the notes
    Box(
        modifier = Modifier.fillMaxWidth().padding(top = ACTION_GAP_ABOVE, bottom = ACTION_GAP_BELOW),
        contentAlignment = Alignment.CenterEnd,
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Surface(
                onClick = { if (label != null) onToggle() else releasePage?.let(uriHandler::openUri) },
                shape = ShapeCache.pill,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = text, style = MaterialTheme.typography.labelLarge)
                    if (label != null) {
                        val arrow =
                            if (label == "Show less") Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown
                        Icon(arrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

// whether the collapsed preview of these notes runs past its lines, measured up front at the width the card gives them
@Composable
private fun rememberPreviewTruncated(
    notes: String?,
    availableWidth: Dp,
): Boolean {
    if (notes == null) return false
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val (preview, skippedIntro) = remember(notes) { releaseNotesPreview(notes) }
    val formatted = preview.formatMarkdownLite()
    val width = with(LocalDensity.current) { availableWidth.roundToPx() }
    return remember(formatted, style, width) {
        skippedIntro ||
            measurer
                .measure(formatted, style, maxLines = COLLAPSED_LINES, constraints = Constraints(maxWidth = width))
                .hasVisualOverflow
    }
}

// one build's version and date, then its notes
@Composable
internal fun BuildNotes(
    build: ArtifactInfo,
    notes: String?,
    collapsed: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = ShapeCache.pill, color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(
                    text = build.patchesVersionName?.let { "${build.versionName}, build $it" } ?: build.versionName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            build.publishedAtMillis?.let {
                Text(
                    text = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        NotesBody(
            text = notes ?: if (build.releasePageUrl() != null) MISSING_WITH_LINK else MISSING,
            collapsed = collapsed,
            muted = notes == null,
        )
    }
}

// a public GitHub release asset's own release page; null for anything else, including private builds
internal fun ArtifactInfo.releasePageUrl(): String? =
    if (requiresAuth) {
        null
    } else {
        RELEASE_ASSET_URL.matchEntire(downloadUrl)?.destructured?.let { (owner, repo, tag) ->
            "https://github.com/$owner/$repo/releases/tag/$tag"
        }
    }

// a few lines of the changes while collapsed, all of it once expanded
@Composable
internal fun NotesBody(
    text: String,
    collapsed: Boolean,
    muted: Boolean = false,
) {
    // collapsed, the preview opens on the changes, past any intro
    val shown = remember(text, collapsed) { if (collapsed) releaseNotesPreview(text).first else unfoldedNotes(text) }
    Text(
        text = shown.formatMarkdownLite(),
        style = MaterialTheme.typography.bodyMedium,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        maxLines = if (collapsed) COLLAPSED_LINES else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
    )
}
