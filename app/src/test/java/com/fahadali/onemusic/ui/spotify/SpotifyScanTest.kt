package com.fahadali.onemusic.ui.spotify

import android.app.Activity
import android.content.Intent
import android.content.MutableContextWrapper
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.search.OnlineSongSearch
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabSettings
import com.fahadali.onemusic.ui.spotify.SpotifyScanService.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SpotifyScanTest {
    private val first = "a".repeat(22)
    private val second = "b".repeat(22)

    private inner class PlaylistPage : WebView(Screens.app()) {
        var reads = 0
        var released = false
        override fun getUrl() = SpotifyBrowserActivity.urlFor(first)
        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            val id = if (reads++ == 0) first else second
            resultCallback?.onReceiveValue("""{"id":"$first","rows":[["$id","List"]],"end":${reads > 1}}""")
        }

        override fun destroy() {
            released = true
            super.destroy()
        }
    }

    private fun transfer(cancel: Boolean) {
        Screens.prepare()
        val app = Screens.app()
        val store = app.graph.spotifyLibrary
        val previous = listOf("c".repeat(22) to "Original")
        store.replace(previous)
        assertTrue(Screens.settleUntil { store.playlists.value == previous })
        val web = PlaylistPage()
        val scan = SpotifyScan(web, first, app.graph.appScope)
        assertTrue(Screens.settleUntil { scan.count.value == 1 })
        assertTrue(SpotifyScanService.start(app, scan))
        assertFalse(SpotifyScanService.start(app, scan))
        val controller = Robolectric.buildService(SpotifyScanService::class.java).create()
        try {
            controller.get().onStartCommand(Intent(app, SpotifyScanService::class.java), 0, 1)
            assertTrue(SpotifyScanService.status.value is Status.Reading)
            if (cancel) {
                SpotifyScanService.cancelScan()
                assertTrue(Screens.settleUntil { SpotifyScanService.status.value == Status.Idle })
                assertEquals(previous, store.playlists.value)
            } else {
                assertTrue(Screens.settleUntil { SpotifyScanService.status.value is Status.Ready })
                val pending = SpotifyScanService.status.value as Status.Ready
                assertEquals(listOf(first, second), pending.result.rows.map { it.first })
                assertEquals(previous, store.playlists.value)
            }
            assertTrue(web.released)
        } finally {
            controller.destroy()
            SpotifyScanService.clear()
        }
    }

    @Test fun completedCatalogueImportsEveryListAndLikesWithoutAnotherTap() {
        Screens.prepare()
        val app = Screens.app()
        var searches = 0
        app.graph.onlineSongSearch = OnlineSongSearch {
            searches++
            Result.success(listOf(Song("example0001", "Light Test", "Band Zero", null)))
        }
        val visits = mutableListOf<String>()
        val web = object : WebView(app) {
            var key = SpotifyBrowserActivity.LIBRARY
            override fun getUrl() = SpotifyBrowserActivity.urlFor(key)
            override fun loadUrl(url: String) {
                key = SpotifyBrowserActivity.targetOf(url)!!
                visits += key
                webViewClient.onPageFinished(this, url)
            }
            override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                val rows = when (key) {
                    SpotifyBrowserActivity.LIBRARY -> """[["$first","One"],["$second","Two"],["$first","Duplicate"]]"""
                    second -> """[["Missing","Band Zero"],["Light Test","Band Zero"]]"""
                    else -> """[["Light Test","Band Zero"]]"""
                }
                resultCallback?.onReceiveValue("""{"id":"$key","rows":$rows,"end":true}""")
            }
        }
        val scan = SpotifyScan(web, SpotifyBrowserActivity.LIBRARY, app.graph.appScope)
        assertTrue(Screens.settleUntil { scan.result.isCompleted })
        assertTrue(SpotifyScanService.start(app, scan))
        val service = Robolectric.buildService(SpotifyScanService::class.java).create()
        try {
            service.get().onStartCommand(Intent(app, SpotifyScanService::class.java), 0, 1)
            assertTrue(Screens.settleUntil { SpotifyScanService.status.value is Status.Imported })
            assertEquals(listOf("liked", first, second), visits)
            val report = SpotifyScanService.status.value as Status.Imported
            assertEquals(3, report.added)
            assertEquals(1, report.unmatched)
            assertEquals(second, report.review.single().id)
            assertEquals(3, searches)
            assertTrue(app.graph.device[DeviceKeys.SPOTIFY_SIGNED_IN])
            assertTrue(app.graph.device[DeviceKeys.SPOTIFY_IMPORTED] > 0)
            assertEquals(3, app.graph.device[DeviceKeys.SPOTIFY_ADDED])
            val tabs = TabSettings(app.graph.settings)
            assertTrue(Screens.settleUntil { tabs.current.isOn(MainTab.SPOTIFY) })
            assertTrue(Screens.settleUntil { app.graph.playlists.playlists.value.orEmpty().count { it.spotifyId != null } == 3 })
        } finally {
            service.destroy()
            SpotifyScanService.clear()
        }
    }

    @Test fun backgroundBrowserRemainsAttachedAndAdvancesAfterActivityCloses() {
        Screens.prepare()
        val app = Screens.app()
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val context = MutableContextWrapper(activity.get())
        var reads = 0
        val browser = object : WebView(context) {
            // ShadowWebView has no renderer to supply a viewport.
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(900, 1200)
            override fun getUrl() = SpotifyBrowserActivity.urlFor(first)
            override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                val response = when {
                    ++reads == 1 -> """{"id":"$first","rows":[["Before","Artist"]],"end":false}"""
                    reads < 5 -> """{"id":"$first","waiting":true}"""
                    reads < 9 -> """{"id":"$first","rows":[],"end":true}"""
                    isAttachedToWindow && width > 0 && height > 0 -> """{"id":"$first","rows":[["After","Artist"]],"end":true}"""
                    else -> """{"id":"$first","rows":[["Before","Artist"]],"end":false}"""
                }
                resultCallback?.onReceiveValue(response)
            }
        }
        activity.get().setContentView(browser, android.view.ViewGroup.LayoutParams(900, 1200))
        Screens.settle(250)
        val scan = SpotifyScan(browser, first, app.graph.appScope)
        assertTrue(Screens.settleUntil { scan.count.value == 1 })
        browser.right = 900
        browser.bottom = 1200
        val window = SpotifyScanWindow.open(browser)
        val service = Robolectric.buildService(SpotifyScanService::class.java).create()
        try {
            assertTrue(SpotifyScanService.start(app, scan))
            scan.window = window
            window.attach(browser, context)
            activity.pause().stop().destroy()
            service.get().onStartCommand(Intent(app, SpotifyScanService::class.java), 0, 1)
            assertTrue(Screens.settleUntil { SpotifyScanService.status.value is Status.Ready })
            val result = (SpotifyScanService.status.value as Status.Ready).result
            assertEquals(listOf("Before", "After"), result.rows.map { it.first })
            assertFalse(result.partial)
            assertFalse(browser.isAttachedToWindow)
            assertTrue(scan.window == null)
        } finally {
            service.destroy()
            SpotifyScanService.clear()
        }
    }

    @Test fun scanContinuesFromTheSamePageAndKeepsPreviousRows() = transfer(false)
    @Test fun cancellingPreservesThePreviousLibrary() = transfer(true)
}
