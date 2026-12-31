package com.fahadali.onemusic.ui.permissions

import com.fahadali.onemusic.engine.settings.PermissionRefusals
import org.junit.Assert.assertEquals
import org.junit.Test

/** The rules that pick Android's prompt or its settings page for a permission, and that read Android's answers. */
class PermissionsDecideTest {

    @Test
    fun grantedIsAllowedWhateverElse() {
        for (refused in listOf(false, true)) for (rationale in listOf(false, true)) {
            assertEquals(Access.ALLOWED, Permissions.decide(granted = true, refusedForGood = refused, showRationale = rationale))
        }
    }

    @Test
    fun notRefusedForGoodShowsThePrompt() {
        assertEquals(Access.ASK, Permissions.decide(granted = false, refusedForGood = false, showRationale = false))
        // Android asks for a reason to be shown after a first refusal, and still shows its prompt.
        assertEquals(Access.ASK, Permissions.decide(granted = false, refusedForGood = false, showRationale = true))
        assertEquals(Access.ASK, Permissions.decide(granted = false, refusedForGood = true, showRationale = true))
    }

    @Test
    fun refusedForGoodOpensSettings() {
        assertEquals(Access.OPEN_SETTINGS, Permissions.decide(granted = false, refusedForGood = true, showRationale = false))
    }

    @Test
    fun aFirstRefusalKeepsThePrompt() {
        // Refused on the first prompt: Android asks for a reason from now on.
        assertEquals(Permissions.Refusal(0, false), Permissions.afterRefusal(askedWithReason = false, reasonNow = true, quietBefore = 0))
    }

    @Test
    fun aSecondRefusalIsForGood() {
        // A reason was asked for before the prompt, and no longer is: "don't ask again", or Android's own second-refusal rule.
        assertEquals(Permissions.Refusal(0, true), Permissions.afterRefusal(askedWithReason = true, reasonNow = false, quietBefore = 0))
    }

    @Test
    fun aDismissedPromptIsNotARefusalForGood() {
        // Back or a tap outside the first prompt (Android 11 and later): no reason asked before or after, and the prompt still shows.
        val once = Permissions.afterRefusal(askedWithReason = false, reasonNow = false, quietBefore = 0)
        assertEquals(Permissions.Refusal(1, false), once)
        assertEquals(Access.ASK, Permissions.decide(granted = false, refusedForGood = once.refusedForGood, showRationale = false))
    }

    @Test
    fun quietRefusalsInARowCountAsForGood() {
        // Android refusing without a prompt each time must not leave a button that does nothing.
        var quiet = 0
        var forGood = false
        repeat(PermissionRefusals.MAX_QUIET) {
            val r = Permissions.afterRefusal(askedWithReason = false, reasonNow = false, quietBefore = quiet)
            quiet = r.quietRefusals
            forGood = r.refusedForGood
        }
        assertEquals(true, forGood)
        assertEquals(Access.OPEN_SETTINGS, Permissions.decide(granted = false, refusedForGood = forGood, showRationale = false))
    }
}
