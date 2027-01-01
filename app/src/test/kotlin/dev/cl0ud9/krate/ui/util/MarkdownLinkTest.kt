package dev.cl0ud9.krate.ui.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownLinkTest {
    @Test
    fun `web addresses are tappable`() {
        assertTrue(isWebLink("https://github.com/Cl0ud-9/Krate"))
        assertTrue(isWebLink("HTTP://example.com"))
    }

    @Test
    fun `other kinds of link are not`() {
        listOf("intent://scan/#Intent;end", "market://details?id=a.b", "tel:123", "content://x/y", "/relative")
            .forEach { assertFalse(it, isWebLink(it)) }
    }
}
