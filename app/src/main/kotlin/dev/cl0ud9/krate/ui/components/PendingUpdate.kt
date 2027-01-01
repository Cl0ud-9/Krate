package dev.cl0ud9.krate.ui.components

import android.content.Context
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.latestArtifact
import dev.cl0ud9.krate.platform.packageinfo.InstalledVersion
import dev.cl0ud9.krate.platform.selfupdate.PlayProtect
import dev.cl0ud9.krate.platform.selfupdate.PlayProtectFlags
import dev.cl0ud9.krate.ui.details.isOlderThanInstalled
import dev.cl0ud9.krate.ui.details.isSignedDifferently

// why an update can't simply go on over what's on the phone: each means uninstalling first, which erases its data
enum class UpdateBlock { SIGNED_DIFFERENTLY, OLDER, REINSTALLS }

// an app's waiting update, as its row tells it
data class PendingUpdate(
    val fromVersion: String?,
    val toVersion: String,
    val block: UpdateBlock?,
)

// [app] already on its theme's track, so its latest build is the one on offer
internal fun pendingUpdateOf(
    app: AppProfile,
    installed: InstalledVersion?,
): PendingUpdate? {
    val artifact = app.latestArtifact ?: return null
    val block =
        when {
            isSignedDifferently(installed, artifact) -> UpdateBlock.SIGNED_DIFFERENTLY
            isOlderThanInstalled(installed, artifact) -> UpdateBlock.OLDER
            app.installationMode == InstallationMode.CLEAN_INSTALL && installed != null -> UpdateBlock.REINSTALLS
            else -> null
        }
    return PendingUpdate(installed?.versionName, artifact.versionName, block)
}

// "1.2 → 1.3", or "New build of 1.3" for a rebuild that keeps the version
internal fun versionStep(update: PendingUpdate): String =
    if (update.fromVersion == null || update.fromVersion == update.toVersion) {
        "New build of ${update.toVersion}"
    } else {
        "${update.fromVersion} → ${update.toVersion}"
    }

// Play Protect stopped this one before, so its page's guide comes first rather than an install from the row
internal fun needsPlayProtectGuide(
    context: Context,
    packageName: String,
): Boolean = PlayProtectFlags.isFlagged(context, packageName) && PlayProtect.pausedForPackage(context) != packageName
