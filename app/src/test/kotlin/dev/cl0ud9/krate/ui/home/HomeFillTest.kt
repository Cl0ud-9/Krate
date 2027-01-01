package dev.cl0ud9.krate.ui.home

import dev.cl0ud9.krate.domain.model.ActivityAction
import dev.cl0ud9.krate.domain.model.ActivityEntry
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SupportStatus
import dev.cl0ud9.krate.platform.packageinfo.InstalledVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DELIVERED = 1_000_000_000L
private const val HOUR = 60L * 60 * 1000

class HomeFillTest {
    private val entry =
        ActivityEntry(
            id = "a",
            appId = "a",
            appName = "a",
            action = ActivityAction.UPDATED,
            timestampMillis = DELIVERED,
        )

    private fun app(
        id: String,
        vararg builds: Pair<String, String>,
    ) = AppProfile(
        id = id,
        displayName = id,
        packageName = "pkg.$id",
        supportStatus = SupportStatus.SUPPORTED,
        installationMode = InstallationMode.UPDATE,
        dependencyIds = emptyList(),
        releaseNotes = null,
        enabled = true,
        artifacts =
            builds.map { (version, notes) ->
                ArtifactInfo(version, "https://example.com", "sha", "cert", releaseNotes = notes)
            },
    )

    private fun installed(
        version: String,
        at: Long,
    ) = InstalledVersion(versionName = version, versionCode = 1, lastUpdateTimeMillis = at)

    private fun rowFor(
        app: AppProfile,
        now: InstalledVersion,
    ) = fillSlip(planSlip(listOf(entry), Look(since = null)), mapOf("a" to app)) { now }.rows.single()

    @Test
    fun `old history takes the installed version and its notes when it is still that delivery`() {
        val row = rowFor(app("a", builds = arrayOf("2.0" to "- Faster search")), installed("2.0", DELIVERED - 1000))

        assertEquals("2.0", row.entry.versionName)
        assertEquals(listOf("Faster search"), row.notes)
    }

    @Test
    fun `an app changed since by something else keeps its old row`() {
        val row = rowFor(app("a", builds = arrayOf("2.0" to "- Faster search")), installed("2.0", DELIVERED + HOUR))

        assertNull(row.entry.versionName)
        assertTrue(row.notes.isEmpty())
    }

    @Test
    fun `builds sharing a version that tell different stories give no note`() {
        val app = app("a", builds = arrayOf("2.0" to "- One thing", "2.0" to "- Another thing"))

        val row = rowFor(app, installed("2.0", DELIVERED))

        assertEquals("2.0", row.entry.versionName)
        assertTrue(row.notes.isEmpty())
    }

    @Test
    fun `tile names drop what only tells builds apart`() {
        assertEquals("YouTube Music", tileName("YouTube Music (ReVanced)"))
        assertEquals("LTE Cleaner", tileName("LTE Cleaner FOSS"))
        assertEquals("MicroG RE", tileName("MicroG RE"))
    }
}
