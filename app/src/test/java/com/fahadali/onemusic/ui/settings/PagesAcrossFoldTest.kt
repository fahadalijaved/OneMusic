package com.fahadali.onemusic.ui.settings

import android.content.Intent
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.TwoStatePreference
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A page of the settings opens again in its other form when the phone is unfolded: with what was chosen on it, and not from under a question. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class PagesAcrossFoldTest {

    private fun open(intent: Intent): ActivityController<SettingsActivity> =
        Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().windowFocusChanged(true).also { Screens.settle(500) }

    private fun unfold(page: ActivityController<SettingsActivity>) {
        RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
        page.configurationChange(Screens.app().resources.configuration)
        Screens.settle(300)
    }

    private val ActivityController<SettingsActivity>.page: Fragment get() = checkNotNull(get().supportFragmentManager.findFragmentById(R.id.settings_page))
    private fun ActivityController<SettingsActivity>.row(key: String): Preference = checkNotNull((page as PreferenceFragmentCompat).findPreference(key))

    @Test
    fun aSmartPlaylistKeepsWhatWasSet() {
        Screens.prepare()
        val folded = open(SettingsActivity.intent(Screens.app(), Page.SMART_PLAYLIST))
        folded.row("smart_favourites").performClick()
        Screens.settle(200)
        unfold(folded)
        assertTrue("the old one goes", folded.get().isFinishing)
        val again = checkNotNull(shadowOf(folded.get()).nextStartedActivity)
        assertTrue(again.getBooleanExtra(SubPages.EXTRA_POP_OVER, false))

        val unfolded = open(again)
        assertTrue("chosen before", (unfolded.row("smart_favourites") as TwoStatePreference).isChecked)
        assertFalse((unfolded.row("smart_on_phone") as TwoStatePreference).isChecked)
        unfolded.pause().stop().destroy()
    }

    @Test
    fun aPageWithAQuestionUpWaitsForTheAnswer() {
        Screens.prepare()
        val folded = open(SettingsActivity.intent(Screens.app(), Page.SMART_PLAYLIST))
        folded.row("smart_name").performClick()
        folded.windowFocusChanged(false)
        unfold(folded)
        assertFalse("the dialog would go with it", folded.get().isFinishing)
        assertNull(shadowOf(folded.get()).nextStartedActivity)

        folded.windowFocusChanged(true)
        Screens.settle(300)
        assertTrue("now it does", folded.get().isFinishing)
        assertNotNull(shadowOf(folded.get()).nextStartedActivity)
    }

    @Test
    fun aPageWaitingForAFileStaysUntilItHasIt() {
        Screens.prepare()
        val folded = open(SettingsActivity.intent(Screens.app(), Page.STORAGE))
        folded.row("restore").performClick()
        Screens.settle(200)
        val asked = checkNotNull(shadowOf(folded.get()).nextStartedActivityForResult)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.intent.action)
        folded.pause()
        unfold(folded)
        assertFalse("the file would come to a page that is gone", folded.get().isFinishing)

        shadowOf(folded.get()).receiveResult(asked.intent, android.app.Activity.RESULT_CANCELED, null)
        folded.resume().windowFocusChanged(true)
        Screens.settle(300)
        assertTrue("none came: it opens again", folded.get().isFinishing)
    }

    /** Settings with its page App update over it, as the app opens them. */
    private fun two(): Pair<ActivityController<SettingsActivity>, ActivityController<SettingsActivity>> {
        SubPages.open(Robolectric.buildActivity(android.app.Activity::class.java).setup().get(), SettingsActivity.intent(Screens.app(), Page.SETTINGS))
        val under = open(shadowOf(Screens.app()).nextStartedActivity)
        SettingsActivity.open(under.get(), Page.UPDATE)
        under.windowFocusChanged(false).pause()
        val over = open(shadowOf(under.get()).nextStartedActivity)
        under.stop()
        return under to over
    }

    /** The pages [by] opened, in their order; what is asked for them comes newest first. */
    private fun opened(by: ActivityController<SettingsActivity>) = generateSequence { shadowOf(by.get()).nextStartedActivity }
        .filter { it.hasExtra(SettingsActivity.EXTRA_PAGE) }
        .map { it.getStringExtra(SettingsActivity.EXTRA_PAGE) to it.getBooleanExtra(SubPages.EXTRA_POP_OVER, false) }.toList().reversed()

    /** What One UI 9 tells a page in a window: the window's width as if it were the screen's. */
    private fun tellOfTheWindowOnly(page: ActivityController<SettingsActivity>) {
        val resources = page.get().resources
        @Suppress("DEPRECATION")
        resources.updateConfiguration(android.content.res.Configuration(resources.configuration).apply { smallestScreenWidthDp = 400; screenWidthDp = 400 }, resources.displayMetrics)
        assertEquals(400, resources.configuration.smallestScreenWidthDp)
        page.windowFocusChanged(true)
        Screens.settle(300)
    }

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun aWindowOpensOnceThoughItIsNarrow() {
        Screens.prepare()
        SubPages.open(Robolectric.buildActivity(android.app.Activity::class.java).setup().get(), SettingsActivity.intent(Screens.app(), Page.SETTINGS))
        val asked = shadowOf(Screens.app()).nextStartedActivity
        assertTrue(asked.getBooleanExtra(SubPages.EXTRA_POP_OVER, false))
        val window = open(asked)
        tellOfTheWindowOnly(window)
        assertFalse("it stays as it is", window.get().isFinishing)
        assertNull(shadowOf(window.get()).nextStartedActivity)

        SettingsActivity.open(window.get(), Page.UPDATE)
        assertTrue("and what it opens is a window too", checkNotNull(shadowOf(window.get()).nextStartedActivity).getBooleanExtra(SubPages.EXTRA_POP_OVER, false))
        window.pause().stop().destroy()
    }

    @Test
    fun twoPagesComeToLieAsTheyLay() {
        Screens.prepare()
        val (under, over) = two()
        unfold(over)
        assertEquals("the one that can't be seen is not told, and opens first all the same", listOf(Page.SETTINGS.name to true, Page.UPDATE.name to true), opened(over))
        assertTrue(under.get().isFinishing && over.get().isFinishing)
    }

    @Test
    fun theOneUnderneathNeverOpensOverTheOneInFront() {
        Screens.prepare()
        val (under, over) = two()
        over.windowFocusChanged(false)
        RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
        val now = Screens.app().resources.configuration
        under.configurationChange(now)
        over.configurationChange(now)
        Screens.settle(300)
        assertFalse("a question is up in front: both wait", under.get().isFinishing || over.get().isFinishing)
        assertNull(shadowOf(under.get()).nextStartedActivity)

        over.windowFocusChanged(true)
        Screens.settle(300)
        assertEquals(listOf(Page.SETTINGS.name to true, Page.UPDATE.name to true), opened(over))
        assertNull(shadowOf(under.get()).nextStartedActivity)
    }

    @Test
    fun aPageThatIsBusyStaysAndTheOneOverItOpensAgain() {
        Screens.prepare()
        val under = open(SettingsActivity.intent(Screens.app(), Page.STORAGE))
        under.row("restore").performClick()
        Screens.settle(200)
        checkNotNull(shadowOf(under.get()).nextStartedActivityForResult)
        SettingsActivity.open(under.get(), Page.UPDATE)
        under.windowFocusChanged(false).pause()
        val over = open(shadowOf(under.get()).nextStartedActivity)
        under.stop()
        unfold(over)
        assertEquals(listOf(Page.UPDATE.name to true), opened(over))
        assertFalse(under.get().isFinishing)
    }
}
