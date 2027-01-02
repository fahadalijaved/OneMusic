package com.fahadali.onemusic.screens

import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.MiniPlayerState
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.search.OnlineSongSearch
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.spotify.SpotifyBrowserActivity
import com.fahadali.onemusic.ui.spotify.SpotifyHistory
import com.fahadali.onemusic.ui.spotify.SpotifyScanService
import com.fahadali.onemusic.ui.spotify.SpotifyViewModel
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.SideMenu
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Offline sample imports, including a synced playlist that has yet to be matched. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SpotifyScreensTest {
    @Test @Config(qualifiers = Screens.PHONE)
    fun phone() = render(false)

    @Test @Config(qualifiers = "w360dp-h780dp-port-420dpi")
    fun narrowPhone() = render(false)

    @Test @Config(qualifiers = "w841dp-h701dp-land-night-420dpi")
    fun unfolded() = render(true)

    private fun render(wide: Boolean) {
        Screens.prepare()
        OnlineFakes.install()
        val app = Screens.app()
        val titles = listOf("Quiet Harbour", "Northern Lines", "Headlights", "Morning Walk", "Under Glass", "Ferry Lights")
        val artists = listOf("Blue Pines", "The Skylarks", "Quarry Road")
        val songs = titles.mapIndexed { i, title ->
            Song("vid%08d".format(i), title, artists[i % artists.size], "https://lh3.googleusercontent.com/fake-song-$i=w120-h120")
        }
        runBlocking {
            app.graph.playlists.importSpotify("liked", "Liked Songs", null, songs.take(2))
            app.graph.playlists.importSpotify("A".repeat(22), "After Hours", null, songs.drop(2))
            app.graph.playlists.importSpotify("B".repeat(22), "Sunday Drive", null, songs.takeLast(2))
        }
        app.graph.spotifyLibrary.replace(listOf("C".repeat(22) to "Fresh finds", "D".repeat(22) to "Acoustic mornings"))
        ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java)).use { sc ->
            sc.onActivity { activity ->
                Screens.settle(600)
                assertTrue(Screens.settleUntil { MainTab.SPOTIFY in activity.shownTabs })
                activity.selectTab(MainTab.SPOTIFY)
                val model = ViewModelProvider(activity)[SpotifyViewModel::class.java]
                val list = activity.findViewById<RecyclerView>(R.id.spotify_home)
                assertTrue(Screens.settleUntil { list.isShown && "Sunday Drive" in Screens.texts(list) })
                Screens.settle(500)
                val mini = activity.findViewById<MiniPlayerView>(R.id.mini_player)
                val original = mini.state
                val originalStyle = mini.nowBar
                mini.bind(MiniPlayerState(idle = false, title = "Headlights", artist = "Blue Pines",
                    artUri = songs.first().thumbnailUrl, spotify = true, canPrevious = true, canNext = true))
                for (compact in listOf(false, true)) {
                    mini.nowBar = compact
                    Screens.shot(activity, if (compact) "spotify-now-bar" else "spotify-library")
                    val badge = mini.findViewById<android.view.View>(R.id.mini_spotify_badge)
                    assertTrue(badge.isShown && badge.right == mini.cover.width && badge.bottom == mini.cover.height)
                }
                mini.nowBar = originalStyle
                mini.bind(original)
                app.graph.onlineSongSearch = OnlineSongSearch { Result.success(listOf(songs.first())) }
                model.receive(Intent().putExtra(SpotifyBrowserActivity.KEY, "C".repeat(22))
                    .putExtra(SpotifyBrowserActivity.TITLE, "Fresh finds")
                    .putStringArrayListExtra(SpotifyBrowserActivity.ROWS, arrayListOf("Quiet Harbour", "Blue Pines")))
                assertTrue(Screens.settleUntil { activity.getString(R.string.spotify_review_action) in Screens.texts(list) })
                assertTrue(activity.getString(R.string.spotify_imported_songs) in Screens.texts(list))
                assertTrue(activity.getString(R.string.spotify_shuffle) in Screens.texts(list))
                Screens.shot(activity, "spotify-review")
                list.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
                val review = activity.findViewById<RecyclerView>(R.id.spotify_list)
                assertTrue(Screens.settleUntil { review.isShown && "Fresh finds" in Screens.texts(review) })
                Screens.shot(activity, "spotify-matches")
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(Screens.settleUntil { list.isShown && activity.getString(R.string.spotify_review_action) in Screens.texts(list) })
                model.home()
                Screens.settle(300)
                if (activity.resources.configuration.screenWidthDp == 360) {
                    list.scrollBy(0, list.height * 2)
                    Screens.settle(400)
                    val last = requireNotNull(list.findViewHolderForAdapterPosition(list.adapter!!.itemCount - 1))
                    assertTrue(last.itemView.bottom <= list.height - list.paddingBottom)
                    assertTrue(list.paddingBottom >= activity.findViewById<android.view.View>(R.id.mini_player).height)
                    Screens.shot(activity, "spotify-end")
                }
                if (wide) {
                    activity.findViewById<SideMenu>(R.id.side_menu).button.performClick()
                    Screens.settle(900)
                    Screens.shot(activity, "spotify-rail")
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SpotifyHistoryScreensTest {
    @Test @Config(qualifiers = Screens.PHONE)
    fun importHistory() = history()

    @Test @Config(qualifiers = "w841dp-h701dp-land-night-420dpi")
    fun unfoldedHistory() = history()

    private fun history() {
        Screens.prepare()
        val app = Screens.app()
        runBlocking {
            app.graph.playlists.importSpotify("liked", "Liked Songs", null,
                listOf(Song("vid00000001", "Quiet Harbour", "Blue Pines", null)))
        }
        SpotifyHistory(app.graph.device).apply {
            checked(true)
            record(SpotifyScanService.Status.Imported(124, 3, 0, false))
        }
        val intent = SettingsActivity.intent(app, SettingsActivity.Page.SPOTIFY)
        ActivityScenario.launch<SettingsActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(androidx.preference.R.id.recycler_view)
                assertTrue(Screens.settleUntil { activity.getString(R.string.spotify_signed_in) in Screens.texts(list) })
                assertTrue(Screens.texts(list).any { "124" in it })
                Screens.shot(activity, "spotify-history")
            }
        }
    }
}
