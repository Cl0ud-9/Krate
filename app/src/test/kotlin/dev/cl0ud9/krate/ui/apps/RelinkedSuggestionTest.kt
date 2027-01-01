package dev.cl0ud9.krate.ui.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class RelinkedSuggestionTest {
    private val empty = SharedSuggestion("", "")

    @Test
    fun `a repository link typed into the box names the suggestion`() {
        assertEquals(
            SharedSuggestion("corner rect", "github.com/racra/corner-rect", githubRepo = "racra/corner-rect"),
            empty.relinked(" github.com/racra/corner-rect "),
        )
    }

    @Test
    fun `owner and repo alone get their site, so the link is accepted`() {
        assertEquals("https://github.com/mihonapp/mihon", empty.relinked("mihonapp/mihon").link)
    }

    @Test
    fun `a lone word is the app's name, not a broken link`() {
        assertEquals(SharedSuggestion("Signal", ""), empty.relinked("Signal"))
    }

    @Test
    fun `a name typed by hand and the reason stay when the link changes`() {
        val draft = SharedSuggestion("My reader", "github.com/mihonapp/mihon", "Manga")

        val relinked = draft.relinked("codeberg.org/someone/reader")

        assertEquals(SharedSuggestion("My reader", "codeberg.org/someone/reader", "Manga"), relinked)
    }

    @Test
    fun `a name worked out from the old link follows the new one`() {
        val draft = empty.relinked("github.com/mihonapp/mihon")

        assertEquals("reader", draft.relinked("github.com/someone/reader").name)
        assertEquals("", draft.relinked("").name)
    }

    @Test
    fun `an untouched link changes nothing`() {
        val shared = SharedSuggestion("", "https://f-droid.org/packages/org.example", "why")

        assertEquals(shared, shared.relinked(shared.link))
    }
}
