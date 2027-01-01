package dev.cl0ud9.krate.ui.apps

import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.DownloadStatus
import dev.cl0ud9.krate.domain.model.InstallStatus
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SupportStatus
import dev.cl0ud9.krate.platform.packageinfo.InstalledVersion
import dev.cl0ud9.krate.platform.work.AppWorkState
import dev.cl0ud9.krate.ui.components.LineTone
import dev.cl0ud9.krate.ui.components.PendingUpdate
import dev.cl0ud9.krate.ui.components.RowUpdate
import dev.cl0ud9.krate.ui.components.UpdateBlock
import dev.cl0ud9.krate.ui.components.idleLine
import dev.cl0ud9.krate.ui.components.pendingUpdateOf
import dev.cl0ud9.krate.ui.components.versionStep
import dev.cl0ud9.krate.ui.updates.UpdateCounts
import dev.cl0ud9.krate.ui.updates.updateAllExplanation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingUpdateTest {
    private val signer = "a".repeat(64)

    private fun app(
        mode: InstallationMode = InstallationMode.UPDATE,
        versionCode: Long = 20,
    ) = AppProfile(
        id = "a",
        displayName = "A",
        packageName = "pkg.a",
        supportStatus = SupportStatus.SUPPORTED,
        installationMode = mode,
        dependencyIds = emptyList(),
        releaseNotes = null,
        enabled = true,
        artifacts =
            listOf(
                ArtifactInfo(
                    versionName = "2.0",
                    downloadUrl = "https://example.invalid/a.apk",
                    sha256 = "b".repeat(64),
                    certificateSha256 = signer,
                    versionCode = versionCode,
                ),
            ),
    )

    private fun installed(
        versionCode: Long = 10,
        signedBy: String? = signer,
    ) = InstalledVersion("1.0", versionCode, signerSha256 = signedBy)

    private fun row(
        block: UpdateBlock? = null,
        queued: Boolean = false,
    ) = RowUpdate(PendingUpdate("1.0", "2.0", block), queued) {}

    @Test
    fun `an ordinary update goes on in place`() {
        val update = pendingUpdateOf(app(), installed())

        assertNull(update?.block)
        assertEquals("1.0 → 2.0", update?.let(::versionStep))
    }

    @Test
    fun `another signer, an older build and a reinstall-only app are each held back`() {
        assertEquals(
            UpdateBlock.SIGNED_DIFFERENTLY,
            pendingUpdateOf(app(), installed(signedBy = "c".repeat(64)))?.block,
        )
        assertEquals(UpdateBlock.OLDER, pendingUpdateOf(app(versionCode = 5), installed())?.block)
        assertEquals(UpdateBlock.REINSTALLS, pendingUpdateOf(app(InstallationMode.CLEAN_INSTALL), installed())?.block)
    }

    @Test
    fun `a rebuild of the same version says so rather than showing it twice`() {
        assertEquals("New build of 2.0", versionStep(PendingUpdate("2.0", "2.0", null)))
        assertEquals("New build of 2.0", versionStep(PendingUpdate(null, "2.0", null)))
    }

    @Test
    fun `the row's line puts its turn first, then what went wrong, then the update`() {
        val failed = AppWorkState(install = InstallStatus.Failed("Not enough space"))

        assertEquals("Waiting its turn", idleLine("2.0", row(queued = true), failed).text)
        assertEquals(LineTone.PROBLEM, idleLine("2.0", row(), failed).tone)
        assertEquals(
            LineTone.PROBLEM,
            idleLine("2.0", row(), AppWorkState(download = DownloadStatus.Failed("Offline"))).tone,
        )
        assertEquals("1.0 → 2.0", idleLine("2.0", row(), AppWorkState()).text)
        assertEquals("1.0 → 2.0 · erases data", idleLine("2.0", row(UpdateBlock.OLDER), AppWorkState()).text)
        assertEquals("Latest 2.0", idleLine("2.0", null, AppWorkState()).text)
    }

    @Test
    fun `saying no to the system dialog is not shown as a failure`() {
        val cancelled = AppWorkState(install = InstallStatus.Failed("Cancelled", userCancelled = true))

        assertEquals(LineTone.PLAIN, idleLine("2.0", null, cancelled).tone)
    }

    @Test
    fun `update all says what it leaves alone`() {
        assertFalse(updateAllExplanation(UpdateCounts(2, 0), true).contains("reinstall"))
        assertTrue(updateAllExplanation(UpdateCounts(2, 1), true).contains("1 app needs a reinstall"))
        assertTrue(updateAllExplanation(UpdateCounts(0, 2), true).startsWith("These need a reinstall"))
    }
}
