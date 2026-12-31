package com.fahadali.onemusic.open

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageFetchers
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.onboarding.OnboardingActivity
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.IOException

/** What another app shares to OneMusic, or a link it opens with it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SharedLinkOpensTest {

    private fun shared(text: String?): Intent? = opened(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))

    private fun opened(intent: Intent): Intent? {
        Screens.prepare()
        val a = Robolectric.buildActivity(OpenMusicActivity::class.java, intent).create().get()
        assertTrue(a.isFinishing)
        return shadowOf(a).nextStartedActivity
    }

    @Test
    fun aPlaylistOpensItsPage() {
        val page = OnlineDetailFragment.page(OnlineTarget(BrowseType.PLAYLIST, "VLPLabc_123"))
        assertEquals(page to true, PageAddress.takeFrom(shared("Evening drive https://music.youtube.com/playlist?list=PLabc_123&si=x")))
        assertEquals(page to true, PageAddress.takeFrom(opened(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/playlist?list=PLabc_123")))))
    }

    @Test
    fun aSongOpensTheMainScreenWhereItPlays() {
        val opened = shared("https://youtu.be/dQw4w9WgXcQ")
        assertEquals(MainActivity::class.java.name, opened?.component?.className)
        assertNull(PageAddress.takeFrom(opened))
    }

    /** Shares a channel's name; what opens after the main screen, once YouTube has said whose name it is ([id]). */
    private fun channel(id: String?): Intent? {
        Screens.prepare()
        val graph = Screens.app().graph
        val before = graph.onlinePages
        val none = PageFetchers(
            songs = { Result.failure(IOException()) }, artist = { Result.failure(IOException()) }, more = { Result.failure(IOException()) }, all = { Result.failure(IOException()) },
            pageAt = { Result.success(id.takeIf { _ -> it == "@some.one" }) },
        )
        graph.onlinePages = OnlinePages(none, null, accountKey = { "test" })
        try {
            val a = Robolectric.buildActivity(OpenMusicActivity::class.java, Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/@some.one?si=x")).create().get()
            val main = shadowOf(a).nextStartedActivity
            assertEquals(MainActivity::class.java.name, main.component?.className)
            assertNull(PageAddress.takeFrom(main))
            Screens.settle(300)
            return shadowOf(Screens.app()).nextStartedActivity
        } finally {
            graph.onlinePages = before
        }
    }

    @Test
    fun aChannelsNameOpensItsPageOverTheMainScreen() {
        assertEquals(OnlineDetailFragment.page(OnlineTarget(BrowseType.ARTIST, "UCabc")) to true, PageAddress.takeFrom(channel("UCabc")))
        assertNull(channel(null))
        assertEquals(Screens.app().getString(R.string.open_link_failed), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun anythingElseIsSaidNotOpened() {
        assertNull(shared("just words"))
        assertEquals(Screens.app().getString(R.string.open_link_none), ShadowToast.getTextOfLatestToast())
        assertNull(shared(null))
        assertNull(shared("https://music.youtube.com/search?q=a"))
        assertEquals(Screens.app().getString(R.string.open_link_other), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun theFirstRunKeepsIt() {
        val asked = shared("https://music.youtube.com/playlist?list=PLabc_123")!!
        val device = Screens.app().graph.device
        device[DeviceKeys.ONBOARDING_DONE] = false
        try {
            val welcome = shadowOf(Robolectric.buildActivity(MainActivity::class.java, asked).create().get()).nextStartedActivity
            assertEquals(OnboardingActivity::class.java.name, welcome.component?.className)
            assertEquals(OnlineDetailFragment.page(OnlineTarget(BrowseType.PLAYLIST, "VLPLabc_123")) to true, PageAddress.takeFrom(welcome))
        } finally {
            device[DeviceKeys.ONBOARDING_DONE] = true
        }
    }

    @Test
    fun itIsInTheShareSheetForText() {
        val app = Screens.app()
        val takes = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("text/plain").addCategory(Intent.CATEGORY_DEFAULT).setPackage(app.packageName), 0)
        assertEquals(listOf(OpenMusicActivity::class.java.name), takes.map { it.activityInfo.name })
    }
}
