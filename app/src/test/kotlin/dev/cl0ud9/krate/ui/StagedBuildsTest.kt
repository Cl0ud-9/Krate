package dev.cl0ud9.krate.ui

import dev.cl0ud9.krate.ui.details.stagedBuilds
import org.junit.Assert.assertEquals
import org.junit.Test

class StagedBuildsTest {
    private fun staged(
        previous: String,
        next: String,
    ) = stagedBuilds(previous.toList(), next.toList()) { it }.joinToString("")

    @Test
    fun `builds in both lists keep their place`() {
        assertEquals("abc", staged("abc", "c"))
        assertEquals("abc", staged("c", "abc"))
        assertEquals("abc", staged("abc", "bc"))
        assertEquals("abc", staged("abc", "abc"))
    }

    @Test
    fun `with nothing shared the new build goes on top`() {
        assertEquals("ba", staged("a", "b"))
        assertEquals("cab", staged("ab", "c"))
    }
}
