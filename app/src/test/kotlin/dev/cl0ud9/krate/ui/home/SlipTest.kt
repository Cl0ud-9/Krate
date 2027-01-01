package dev.cl0ud9.krate.ui.home

import dev.cl0ud9.krate.data.activity.INSTALL_FAILURE_PREFIX
import dev.cl0ud9.krate.domain.model.ActivityAction
import dev.cl0ud9.krate.domain.model.ActivityEntry
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.InstallationMode
import dev.cl0ud9.krate.domain.model.SupportStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlipTest {
    private fun entry(
        appId: String,
        at: Long,
        action: ActivityAction = ActivityAction.UPDATED,
        buildKey: String? = null,
    ) = ActivityEntry(
        id = "$appId-$at",
        appId = appId,
        appName = appId,
        action = action,
        timestampMillis = at,
        packageName = "pkg.$appId",
        buildKey = buildKey,
    )

    private fun app(
        id: String,
        vararg builds: Pair<String, String?>,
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

    private fun ids(entries: List<ActivityEntry>) = entries.map { it.appId }

    @Test
    fun `the first look ever is a last delivery, not an arrival`() {
        val plan = planSlip(listOf(entry("a", 10)), Look(since = null))

        assertFalse(plan.arrivedWhileAway)
        assertEquals(listOf("a"), ids(plan.top))
    }

    @Test
    fun `what came after the last look is listed on its own as arrived`() {
        val entries = listOf(entry("new", 30), entry("old", 10), entry("older", 5))

        val plan = planSlip(entries, Look(since = 20))

        assertTrue(plan.arrivedWhileAway)
        assertEquals(listOf("new"), ids(plan.top))
        assertEquals(listOf("old", "older"), ids(plan.older))
    }

    @Test
    fun `with nothing new the latest three show and the rest are folded away`() {
        val entries = (1L..5L).map { entry("app$it", it) }

        val plan = planSlip(entries, Look(since = 100))

        assertFalse(plan.arrivedWhileAway)
        assertEquals(listOf("app5", "app4", "app3"), ids(plan.top))
        assertEquals(listOf("app2", "app1"), ids(plan.older))
    }

    @Test
    fun `a delivery landing while Home is watched doesn't count as arriving while away`() {
        val entries = listOf(entry("live", 60), entry("seen", 10))

        val plan = planSlip(entries, Look(since = 20, until = 50))

        assertFalse(plan.arrivedWhileAway)
        assertEquals(listOf("live", "seen"), ids(plan.top))
    }

    @Test
    fun `one landing while watched joins the ones that arrived while away`() {
        val entries = listOf(entry("live", 60), entry("away", 30), entry("seen", 10))

        val plan = planSlip(entries, Look(since = 20, until = 50))

        assertTrue(plan.arrivedWhileAway)
        assertEquals(listOf("live", "away"), ids(plan.top))
    }

    @Test
    fun `each app has one row, by the last thing that happened to it`() {
        val entries =
            listOf(
                entry("a", 10, ActivityAction.INSTALLED),
                entry("a", 20),
                entry("b", 15, ActivityAction.INSTALLED),
                entry("b", 25, ActivityAction.UNINSTALLED),
                entry("c", 30, ActivityAction.FAILED),
            )

        val plan = planSlip(entries, Look(since = null))

        assertEquals(listOf("a"), ids(plan.top))
        assertEquals(20L, plan.top.single().timestampMillis)
        assertEquals(listOf("b"), ids(plan.older))
        assertEquals(ActivityAction.UNINSTALLED, plan.older.single().action)
    }

    @Test
    fun `an app installed again after an uninstall is a delivery`() {
        val entries = listOf(entry("a", 30, ActivityAction.INSTALLED), entry("a", 20, ActivityAction.UNINSTALLED))

        val plan = planSlip(entries, Look(since = null))

        assertEquals(listOf("a"), ids(plan.top))
        assertTrue(plan.older.isEmpty())
    }

    @Test
    fun `a failure stays until it is followed by something that worked`() {
        val entries =
            listOf(
                entry("waiting", 40, ActivityAction.FAILED),
                entry("waiting", 10),
                entry("fixed", 30),
                entry("fixed", 20, ActivityAction.FAILED),
            )

        assertEquals(listOf("waiting"), ids(openFailures(entries)))
    }

    @Test
    fun `pending updates are split by whether they go on by themselves`() {
        val pending = listOf(app("auto"), app("manual"), app("other"))

        val needs = needsOf(pending, setOf("auto"), emptyList(), pending.associateBy { it.id })

        assertEquals(2, needs.needOk)
        assertEquals(1, needs.automatic)
        assertEquals(3, needs.pending)
    }

    @Test
    fun `a failure wants the person even with nothing pending, and keeps a gone app's name`() {
        val needs = needsOf(emptyList(), emptySet(), listOf(entry("gone", 1, ActivityAction.FAILED)), emptyMap())

        assertNull(needs.failures.single().app)
        assertEquals(
            "gone",
            needs.failures
                .single()
                .entry.appName,
        )
    }

    @Test
    fun `the status card says only what is true`() {
        assertEquals("Looking at your apps.", heroLine(null))
        assertEquals("Every installed app is on its latest version.", heroLine(Needs(0, 0, emptyList())))
        assertEquals("1 update is ready to install.", heroLine(Needs(1, 0, emptyList())))
        assertEquals("3 updates are ready to install.", heroLine(Needs(3, 0, emptyList())))
        assertEquals("1 update will install by itself.", heroLine(Needs(0, 1, emptyList())))
        assertEquals("2 updates will install by themselves.", heroLine(Needs(0, 2, emptyList())))
        assertEquals("1 ready to install, 2 more on the way by itself.", heroLine(Needs(1, 2, emptyList())))
    }

    @Test
    fun `a failure's reason loses its log prefix and is never blank`() {
        assertEquals("No space left", failureReason("$INSTALL_FAILURE_PREFIX No space left"))
        assertEquals("It didn't finish. Try again.", failureReason(null))
    }

    @Test
    fun `notes come from the build that arrived, and only for the newest row`() {
        val notes = "- First change\n- Second change\n- Third change"
        val apps = listOf(app("a", "2.0" to notes, "1.0" to "- Old change"), app("b", "1.0" to notes))
        val plan =
            planSlip(listOf(entry("a", 20, buildKey = "2.0"), entry("b", 10, buildKey = "1.0")), Look(since = null))

        val slip = fillSlip(plan, apps.associateBy { it.id })

        assertEquals(listOf("First change", "Second change"), slip.rows[0].notes)
        assertTrue(slip.rows[1].notes.isEmpty())
    }

    @Test
    fun `an entry with no matching build has no note`() {
        val apps = mapOf("a" to app("a", "2.0" to "- Something new"))
        val old = planSlip(listOf(entry("a", 20)), Look(since = null))
        val pruned = planSlip(listOf(entry("a", 20, buildKey = "1.0")), Look(since = null))

        assertTrue(
            fillSlip(old, apps)
                .rows
                .single()
                .notes
                .isEmpty(),
        )
        assertTrue(
            fillSlip(pruned, apps)
                .rows
                .single()
                .notes
                .isEmpty(),
        )
    }
}
