package dev.cl0ud9.krate.ui.home

import dev.cl0ud9.krate.data.activity.DOWNLOAD_FAILURE_PREFIX
import dev.cl0ud9.krate.data.activity.INSTALL_FAILURE_PREFIX
import dev.cl0ud9.krate.domain.model.ActivityAction
import dev.cl0ud9.krate.domain.model.ActivityEntry
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SupportStatus
import dev.cl0ud9.krate.domain.repository.buildKey
import dev.cl0ud9.krate.platform.packageinfo.InstalledVersion
import kotlin.math.abs

private const val SLIP_ROWS = 3

// how far apart Android's install time and the log's can be and still mean the same delivery
private const val SAME_DELIVERY_MS = 10L * 60 * 1000

// when the slip was last looked at: what arrived after [since] is new, and anything after [until] (when Home came to
// the front) landed while the person was watching. [since] is null until Home has been left for the first time
internal data class Look(
    val since: Long?,
    val until: Long = Long.MAX_VALUE,
)

// which log entries go on the slip and which are folded away under it
internal data class SlipPlan(
    val arrivedWhileAway: Boolean,
    val top: List<ActivityEntry>,
    val older: List<ActivityEntry>,
)

// one row per app, by the last thing that happened to it; uninstalls are history, so they only show folded away
internal fun planSlip(
    entries: List<ActivityEntry>,
    look: Look,
): SlipPlan {
    val latest =
        entries
            .filter { it.action != ActivityAction.FAILED }
            .sortedByDescending { it.timestampMillis }
            .distinctBy { it.appId }
    val delivered = latest.filter { it.action != ActivityAction.UNINSTALLED }
    val fresh = look.since?.let { since -> delivered.filter { it.timestampMillis > since } }.orEmpty()
    // under "Updated while you were away" only what is new is listed, so the title is true of every row
    val arrived = fresh.any { it.timestampMillis <= look.until }
    val top = (if (arrived) fresh else delivered).take(SLIP_ROWS)
    return SlipPlan(arrived, top, latest - top.toSet())
}

// failed downloads and installs still waiting on the person, one per app; one that has since worked (or been
// uninstalled) is settled
internal fun openFailures(entries: List<ActivityEntry>): List<ActivityEntry> =
    entries
        .filter { it.action == ActivityAction.FAILED }
        .sortedByDescending { it.timestampMillis }
        .distinctBy { it.appId }
        .filter { failure ->
            entries.none {
                it.appId == failure.appId &&
                    it.action != ActivityAction.FAILED &&
                    it.timestampMillis > failure.timestampMillis
            }
        }

internal fun failureReason(detail: String?): String =
    detail
        .orEmpty()
        .removePrefix(DOWNLOAD_FAILURE_PREFIX)
        .removePrefix(INSTALL_FAILURE_PREFIX)
        .trim()
        .ifEmpty { "It didn't finish. Try again." }

internal data class SlipItem(
    val entry: ActivityEntry,
    // null once the app has left the catalog: there's no icon to fly to its page
    val app: AppProfile?,
    val notes: List<String>,
)

internal data class FailureItem(
    val entry: ActivityEntry,
    val app: AppProfile?,
)

// the pending updates split by whether they go on by themselves, and what failed
internal data class Needs(
    val needOk: Int,
    val automatic: Int,
    val failures: List<FailureItem>,
) {
    val pending: Int get() = needOk + automatic
}

internal fun needsOf(
    pending: List<AppProfile>,
    installingThemselves: Set<String>,
    entries: List<ActivityEntry>,
    appsById: Map<String, AppProfile>,
): Needs {
    val automatic = pending.count { it.id in installingThemselves }
    val failures = openFailures(entries).map { FailureItem(it, appsById[it.appId]) }
    return Needs(pending.size - automatic, automatic, failures)
}

internal data class Slip(
    val arrivedWhileAway: Boolean,
    val rows: List<SlipItem>,
    val older: List<SlipItem>,
) {
    val isEmpty: Boolean get() = rows.isEmpty() && older.isEmpty()
}

// history from before versions were noted: the installed version stands in, but only while the app on the phone is
// still the one Krate put there
internal fun deliveredVersion(
    entry: ActivityEntry,
    installed: InstalledVersion?,
): String? =
    installed
        ?.takeIf { abs(it.lastUpdateTimeMillis - entry.timestampMillis) <= SAME_DELIVERY_MS }
        ?.versionName

// the notes of the build that arrived. With only a version to go by, builds sharing it must agree on them
private fun notesFor(
    app: AppProfile,
    buildKey: String?,
    version: String?,
): String? {
    val exact = app.artifacts.find { it.buildKey == buildKey }
    if (exact != null) return exact.releaseNotes
    return app.artifacts
        .filter { it.versionName == version }
        .map { it.releaseNotes }
        .distinct()
        .singleOrNull()
}

// the plan with each row's app, and on the newest one the lines on what changed
internal fun fillSlip(
    plan: SlipPlan,
    appsById: Map<String, AppProfile>,
    installedNow: (AppProfile) -> InstalledVersion? = { null },
): Slip {
    fun item(
        entry: ActivityEntry,
        withNotes: Boolean,
    ): SlipItem {
        val app = appsById[entry.appId]
        val known = app?.takeIf { entry.action != ActivityAction.UNINSTALLED }
        val standIn = known?.takeIf { entry.versionName == null }?.let { deliveredVersion(entry, installedNow(it)) }
        val notes = if (withNotes) known?.let { notesFor(it, entry.buildKey, standIn) } else null
        return SlipItem(
            entry = if (standIn != null) entry.copy(versionName = standIn) else entry,
            app = app,
            notes = headlines(releaseNoteLines(notes, Int.MAX_VALUE)),
        )
    }
    return Slip(
        arrivedWhileAway = plan.arrivedWhileAway,
        rows = plan.top.mapIndexed { index, entry -> item(entry, withNotes = index == 0) },
        older = plan.older.map { item(it, withNotes = false) },
    )
}

// just enough of an app for its avatar: the name for its initial, the package for its icon if it's still installed
internal fun goneApp(entry: ActivityEntry): AppProfile =
    AppProfile(
        id = entry.appId,
        displayName = entry.appName,
        packageName = entry.packageName.orEmpty(),
        supportStatus = SupportStatus.SUPPORTED,
        installationMode = InstallationMode.UPDATE,
        dependencyIds = emptyList(),
        releaseNotes = null,
        enabled = true,
        artifacts = emptyList(),
    )
