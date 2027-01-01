package dev.cl0ud9.krate.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlipNotesTest {
    @Test
    fun `prefixes, credits and pull request links go`() {
        val notes =
            """
            ## What's Changed
            * fix(maps): Apply the map renderer setting by @someone in https://github.com/a/b/pull/405
            * feat!: **Dark** mode for [settings](https://example.com) (#12) by @renovate[bot] in #13


            **Full Changelog**: https://github.com/a/b/compare/1...2
            """.trimIndent()

        assertEquals(
            listOf("Apply the map renderer setting", "Dark mode for settings"),
            releaseNoteLines(notes, 2),
        )
    }

    @Test
    fun `commit and issue references from generated changelogs go`() {
        val notes =
            """
            ## [1.2.0](https://github.com/a/b/compare/v1.1.0...v1.2.0)

            ### Bug Fixes

            * **YouTube - Hide ads:** Hide the new banner ([#1234](https://github.com/a/b/issues/1234)) ([abc1234](https://github.com/a/b/commit/abc1234)), closes [#99](https://github.com/a/b/issues/99)
            """.trimIndent()

        assertEquals(listOf("YouTube - Hide ads: Hide the new banner"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `a donation plea, a warning and a pointer to old notes are never shown`() {
        val notes =
            """
            Consider supporting the development on [Patreon](https://www.patreon.com/mihon/membership) to help!

            Check out the [past release notes](https://github.com/mihonapp/mihon/releases) if you're upgrading.

            <!-->

            > [!NOTE]
            > ### This is the last major version to support the old backup format.

            ### ✨ New Features
            - Added a Time Format setting (Settings → Appearance) (@MajorTanya)
            """.trimIndent()

        assertEquals(listOf("Added a Time Format setting (Settings → Appearance)"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `a personal intro is passed over and dependency bumps give way to real changes`() {
        val notes =
            """
            I've been very busy in real life, that I didn't have time to maintain my projects.
            The changes below mostly is just bug fixes

            + Update dependencies
            	+ Java Toolchain: 21 > 25
            	+ Target/Compile SDK: 35 > 36
            + Code cleanups
            + Fix grid button style on landscape UI
            + Remove baseline profile (For some reason my device cant initiate any tests,
              so i removed it
            """.trimIndent()

        assertEquals(listOf("Fix grid button style on landscape UI"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `lines written for developers give way to ones written for people`() {
        val notes = "+ use `buildString` not `StringBuilder`\n+ Migrate to Fragments\n+ Fix the grid on landscape"

        assertEquals(listOf("Fix the grid on landscape"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `star bullets start with a capital and a trailing paragraph is not glued on`() {
        val notes = "* support Android 17\n* fix force-stop\n\nUPD: removed dependency metadata from APK"

        assertEquals(listOf("Support Android 17", "Fix force-stop"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `a release that is all upkeep says so in one line`() {
        val notes = "* chore(deps): bump okhttp from 4.1 to 4.2 by @dependabot in https://github.com/a/b/pull/1"

        assertEquals(listOf(UPKEEP_ONLY), releaseNoteLines(notes, 2))
        assertEquals(listOf(UPKEEP_ONLY), releaseNoteLines("+ Code cleanups\n+ Fix compiler warnings", 2))
    }

    @Test
    fun `a plain sentence with no list is shown`() {
        assertEquals(
            listOf("Improved playback on slow networks"),
            releaseNoteLines("Improved playback on slow networks.", 2),
        )
    }

    @Test
    fun `contributors, checksums and files are not changes`() {
        val notes =
            """
            ## New Contributors
            * @someone made their first contribution in https://github.com/a/b/pull/1

            ## Checksums
            - app.apk: 0f3a

            ### Downloads
            - Pick app-arm64.apk for most phones
            """.trimIndent()

        assertTrue(releaseNoteLines(notes, 2).isEmpty())
    }

    @Test
    fun `a label with its changes nested under it gives the changes`() {
        val notes = "- Reader:\n  - Fixed page turning\n- Library:\n  - Faster sorting"

        assertEquals(listOf("Fixed page turning", "Faster sorting"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `a line cut off by the catalog's limit is dropped`() {
        val notes = "- A whole line\n- " + "cut ".repeat(500)

        assertEquals(listOf("A whole line"), releaseNoteLines(notes, 2))
    }

    @Test
    fun `headlines are the short changes, or else the first alone`() {
        val long = "Keep the daily update check alarm from being postponed"

        assertEquals(listOf("One", "Two"), headlines(listOf(long, "One", "Two", "Three")))
        assertEquals(listOf(long), headlines(listOf(long, "$long again")))
        assertTrue(headlines(emptyList()).isEmpty())
    }

    @Test
    fun `no notes means no lines`() {
        assertTrue(releaseNoteLines(null, 2).isEmpty())
        assertTrue(releaseNoteLines("   ", 2).isEmpty())
        assertTrue(releaseNoteLines("https://github.com/a/b/releases", 2).isEmpty())
    }
}
