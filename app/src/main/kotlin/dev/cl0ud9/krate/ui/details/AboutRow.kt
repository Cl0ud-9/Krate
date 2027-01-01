package dev.cl0ud9.krate.ui.details

import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SetupKind
import dev.cl0ud9.krate.domain.model.SetupStep
import dev.cl0ud9.krate.domain.model.SupportStatus
import dev.cl0ud9.krate.domain.model.isTracked
import dev.cl0ud9.krate.domain.model.latestArtifact

// what the app's page shows: a part with nothing to say is left out, and nothing is said twice

// the rows of "What's in the Krate", in order
internal enum class AboutRow {
    WHAT_IT_DOES,
    SOURCE,
    HOW_UPDATES_LAND,
    NEEDS,
    ASKS_FOR,
    TEST_VERSIONS,
    STOP_TRACKING,
}

internal fun aboutRows(
    app: AppProfile,
    hasDependencies: Boolean,
    installed: Boolean,
): List<AboutRow> =
    listOfNotNull(
        AboutRow.WHAT_IT_DOES.takeIf { app.highlights.isNotEmpty() },
        AboutRow.SOURCE.takeIf { sourceOf(app) != null },
        // the usual update keeps the app's data and needs no words; one that erases it does
        AboutRow.HOW_UPDATES_LAND.takeIf { app.installationMode == InstallationMode.CLEAN_INSTALL },
        AboutRow.NEEDS.takeIf { hasDependencies },
        // once it's installed, "Set it up" has these, each ticked off as it's done
        AboutRow.ASKS_FOR.takeIf { !installed && askedSteps(app).isNotEmpty() },
        AboutRow.TEST_VERSIONS.takeIf { app.isTracked },
        AboutRow.STOP_TRACKING.takeIf { app.isTracked },
    )

// the permissions and switches it will ask for; steps done inside the app aren't among them
internal fun askedSteps(app: AppProfile): List<SetupStep> =
    app.guide
        ?.setup
        ?.filter { it.kind != SetupKind.IN_APP }
        .orEmpty()

// the newest version, under the name, only before installing: after that the foot of the card says what's on the
// phone, and the card below it says when there's something newer
internal fun latestVersionToShow(
    app: AppProfile,
    installed: Boolean,
): String? = app.latestArtifact?.versionName?.takeUnless { installed }

// whether there's anything on the line of badges under the name
internal fun hasHeaderBadges(
    app: AppProfile,
    latestVersion: String?,
): Boolean = latestVersion != null || app.isTracked || app.supportStatus != SupportStatus.SUPPORTED

// notes to read, or at least a release page to open
internal fun hasReleaseNotes(
    app: AppProfile,
    builds: List<ArtifactInfo>,
): Boolean = builds.any { notesFor(app, builds, it) != null } || builds.firstOrNull()?.releasePageUrl() != null
