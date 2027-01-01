package dev.cl0ud9.krate.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAskTest {
    @Test
    fun `Android 13 and newer prompts while the permission is missing`() {
        assertTrue(canPromptForNotifications(sdk = 33, granted = false, hasActivity = true))
    }

    @Test
    fun `older phones, an allowed permission or no window go to settings instead`() {
        assertFalse(canPromptForNotifications(sdk = 32, granted = false, hasActivity = true))
        assertFalse(canPromptForNotifications(sdk = 34, granted = true, hasActivity = true))
        assertFalse(canPromptForNotifications(sdk = 34, granted = false, hasActivity = false))
    }

    @Test
    fun `a refusal Android gave without asking opens settings`() {
        assertTrue(
            refusedWithoutAsking(
                granted = false,
                explainBefore = false,
                explainAfter = false,
                answeredAfterMillis = 40,
            ),
        )
    }

    @Test
    fun `a refusal the person just gave is left alone`() {
        // the first "Don't allow", then the second and last one
        assertFalse(
            refusedWithoutAsking(granted = false, explainBefore = false, explainAfter = true, answeredAfterMillis = 40),
        )
        assertFalse(
            refusedWithoutAsking(granted = false, explainBefore = true, explainAfter = false, answeredAfterMillis = 40),
        )
        assertFalse(
            refusedWithoutAsking(granted = true, explainBefore = false, explainAfter = false, answeredAfterMillis = 40),
        )
    }

    @Test
    fun `a prompt the person closed themselves does not open settings`() {
        assertFalse(
            refusedWithoutAsking(
                granted = false,
                explainBefore = false,
                explainAfter = false,
                answeredAfterMillis = 900,
            ),
        )
    }
}
