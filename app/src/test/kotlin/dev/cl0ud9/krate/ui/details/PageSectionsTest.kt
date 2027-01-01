package dev.cl0ud9.krate.ui.details

import dev.cl0ud9.krate.domain.model.AppGuide
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SetupKind
import dev.cl0ud9.krate.domain.model.SetupStep
import dev.cl0ud9.krate.domain.model.SupportStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSectionsTest {
    private val build =
        ArtifactInfo(
            versionName = "1.2",
            downloadUrl = "https://example.com/app.apk",
            sha256 = "",
            certificateSha256 = "",
        )

    private val plain =
        AppProfile(
            id = "app",
            displayName = "App",
            packageName = "com.example.app",
            supportStatus = SupportStatus.SUPPORTED,
            installationMode = InstallationMode.UPDATE,
            dependencyIds = emptyList(),
            releaseNotes = null,
            enabled = true,
            artifacts = listOf(build),
        )

    private val asking =
        plain.copy(
            guide =
                AppGuide(
                    setup =
                        listOf(
                            SetupStep(SetupKind.ACCESSIBILITY, "Accessibility", ""),
                            SetupStep(SetupKind.IN_APP, "Sign in", ""),
                        ),
                ),
        )

    @Test
    fun `an app with nothing to say has no rows at all`() {
        assertEquals(emptyList<AboutRow>(), aboutRows(plain, hasDependencies = false, installed = false))
    }

    @Test
    fun `needs shows only when it needs something`() {
        assertEquals(listOf(AboutRow.NEEDS), aboutRows(plain, hasDependencies = true, installed = false))
    }

    @Test
    fun `how updates land shows only when an update erases data`() {
        val clean = plain.copy(installationMode = InstallationMode.CLEAN_INSTALL)

        listOf(false, true).forEach { installed ->
            assertEquals(listOf(AboutRow.HOW_UPDATES_LAND), aboutRows(clean, false, installed))
        }
    }

    @Test
    fun `what it asks for is said before installing and left to the setup card after`() {
        assertEquals(listOf(AboutRow.ASKS_FOR), aboutRows(asking, hasDependencies = false, installed = false))
        assertEquals(emptyList<AboutRow>(), aboutRows(asking, hasDependencies = false, installed = true))
        assertEquals(listOf("Accessibility"), askedSteps(asking).map { it.title })
    }

    @Test
    fun `a tracked app keeps its source and its controls`() {
        val tracked = plain.copy(trackedRepo = "owner/repo", highlights = listOf("Plays music"))
        val rows =
            listOf(AboutRow.WHAT_IT_DOES, AboutRow.SOURCE, AboutRow.TEST_VERSIONS, AboutRow.STOP_TRACKING)

        assertEquals(rows, aboutRows(tracked, hasDependencies = false, installed = true))
    }

    @Test
    fun `the newest version is under the name only before installing`() {
        assertEquals("1.2", latestVersionToShow(plain, installed = false))
        assertNull(latestVersionToShow(plain, installed = true))
        assertNull(latestVersionToShow(plain.copy(artifacts = emptyList()), installed = false))
    }

    @Test
    fun `the badge line goes when it has nothing on it`() {
        assertFalse(hasHeaderBadges(plain, latestVersion = null))
        assertTrue(hasHeaderBadges(plain, latestVersion = "1.2"))
        assertTrue(hasHeaderBadges(plain.copy(supportStatus = SupportStatus.BETA), latestVersion = null))
    }

    @Test
    fun `release notes show only when there's something to read or open`() {
        val released = build.copy(downloadUrl = "https://github.com/owner/repo/releases/download/v1/app.apk")

        assertFalse(hasReleaseNotes(plain, listOf(build)))
        assertFalse(hasReleaseNotes(plain, emptyList()))
        assertTrue(hasReleaseNotes(plain, listOf(build.copy(releaseNotes = "Fixes."))))
        assertTrue(hasReleaseNotes(plain.copy(releaseNotes = "Fixes."), listOf(build)))
        assertTrue(hasReleaseNotes(plain, listOf(released)))
    }
}
