package com.fahadali.onemusic.ui.spotify

import android.content.Intent
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.descendants
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SpotifySettingsTest {
    @Test
    fun libraryIsAvailableWithTabHiddenAndToggleUsesManageTabs() {
        Screens.prepare()
        Screens.app().graph.device[DeviceKeys.SPOTIFY_TAB_REVEALED] = true
        val tabs = TabSettings(Screens.app().graph.settings)
        val original = tabs.current
        tabs.save(original.withTab(MainTab.SPOTIFY, false))
        val intent = SettingsActivity.intent(Screens.app(), SettingsActivity.Page.SPOTIFY)
        ActivityScenario.launch<SettingsActivity>(intent).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(600)
                val list = a.findViewById<RecyclerView>(androidx.preference.R.id.recycler_view)
                fun shows(id: Int) = list.descendants.filterIsInstance<TextView>().any { it.text == a.getString(id) }
                assertTrue(shows(R.string.spotify_browse))
                assertTrue(shows(R.string.spotify_account_unknown))

                assertTrue(shows(R.string.spotify_tab_visible))
                assertFalse(tabs.current.isOn(MainTab.SPOTIFY))
                val page = a.supportFragmentManager.findFragmentById(R.id.settings_page) as SpotifySettingsFragment
                assertEquals(a.getString(R.string.spotify_liked), page.findPreference<Preference>("liked")?.title)
                val toggle = requireNotNull(page.findPreference<SwitchPreferenceCompat>("spotify_tab"))
                assertFalse(toggle.isChecked)
                toggle.performClick()
                Screens.settle(300)
                assertTrue(tabs.current.isOn(MainTab.SPOTIFY))
            }
        }
    }

    @Test
    fun accountHeaderAndNetworkRowsUseTheAccountPagePreferences() {
        Screens.prepare()
        val app = Screens.app()
        app.graph.runtime[NETWORK_STATE] = NetworkState.OFFLINE
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(app, SettingsActivity.Page.SPOTIFY)).use { sc ->
            sc.onActivity { activity ->
                Screens.settle(500)
                val page = activity.supportFragmentManager.findFragmentById(R.id.settings_page) as SpotifySettingsFragment
                val header = requireNotNull(page.findPreference<Preference>("account_header"))
                assertEquals(R.layout.pref_spotify_header, header.layoutResource)
                val sync = requireNotNull(page.findPreference<Preference>("sync"))
                assertFalse(sync.isEnabled)
                assertEquals(activity.getString(R.string.account_needs_network), sync.summary)
                assertFalse(requireNotNull(page.findPreference<SwitchPreferenceCompat>("spotify_tab")).isVisible)
                app.graph.runtime[NETWORK_STATE] = NetworkState.UNMETERED
                assertTrue(Screens.settleUntil { sync.isEnabled })
                assertEquals(activity.getString(R.string.spotify_library_help), sync.summary)
            }
        }
    }

    @Test
    fun browserStartsOnDesktopAndContinuesAutomaticallyAfterLogin() {
        Screens.prepare()
        val intent = Intent(Screens.app(), SpotifyBrowserActivity::class.java)
            .putExtra(SpotifyBrowserActivity.KEY, SpotifyBrowserActivity.LIBRARY)
        ActivityScenario.launch<SpotifyBrowserActivity>(intent).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(250)
                val page = a.findViewById<FrameLayout>(R.id.sign_in_page)
                val web = page.getChildAt(0) as WebView
                val action = a.findViewById<Button>(R.id.sign_in_use)
                assertEquals(a.getString(R.string.spotify_sync_library), action.text.toString())
                assertTrue(page.isShown)
                assertFalse(action.isEnabled)
                assertEquals("https://open.spotify.com/collection/playlists", web.url)
                assertTrue(web.settings.useWideViewPort)
                assertTrue(web.settings.builtInZoomControls)
                assertFalse(web.settings.userAgentString.contains("Mobile"))
                web.loadUrl("https://accounts.spotify.com/login")
                web.webViewClient.onPageFinished(web, web.url!!)
                assertFalse(action.isEnabled)
                web.loadUrl("https://open.spotify.com/collection/playlists")
                web.webViewClient.onPageFinished(web, web.url!!)
                assertEquals(a.getString(android.R.string.cancel), action.text.toString())
            }
        }
    }

    @Test
    fun managingSignInDoesNotImportTheLibrary() {
        Screens.prepare()
        val intent = Intent(Screens.app(), SpotifyBrowserActivity::class.java)
            .putExtra(SpotifyBrowserActivity.KEY, SpotifyBrowserActivity.ACCOUNT)
        ActivityScenario.launch<SpotifyBrowserActivity>(intent).use { scenario ->
            scenario.onActivity { a ->
                val web = a.findViewById<FrameLayout>(R.id.sign_in_page).getChildAt(0) as WebView
                val action = a.findViewById<Button>(R.id.sign_in_use)
                assertEquals("https://open.spotify.com/", web.url)
                web.loadUrl("https://open.spotify.com/collection/playlists")
                web.webViewClient.onPageFinished(web, web.url!!)
                assertTrue(action.isEnabled)
                assertEquals(a.getString(R.string.spotify_web_done), action.text.toString())
                assertEquals(SpotifyScanService.Status.Idle, SpotifyScanService.status.value)
            }
        }
    }

    @Test
    fun largeLibrariesUseOnePlaylistPicker() {
        Screens.prepare()
        val app = Screens.app()
        val library = List(80) { it.toString().padStart(22, '0') to "Playlist $it" }
        app.graph.spotifyLibrary.replace(library)
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(app, SettingsActivity.Page.SPOTIFY)).use { sc ->
            sc.onActivity { activity ->
                val page = activity.supportFragmentManager.findFragmentById(R.id.settings_page) as SpotifySettingsFragment
                assertTrue(Screens.settleUntil { page.findPreference<Preference>("playlists") != null })
                assertTrue(page.findPreference<Preference>("remote_" + library.first().first) == null)
                assertTrue(page.findPreference<Preference>("last_import")?.isVisible == false)
                page.findPreference<Preference>("clear")!!.performClick()
                assertTrue(page.isBusy)
                assertEquals(library, app.graph.spotifyLibrary.playlists.value)
            }
        }
    }

    @Test
    fun libraryPersistsDistinctListsAndCanBeClearedWithoutTouchingLocalPlaylists() {
        val directory = Screens.app().noBackupFilesDir.resolve("library-test").apply { mkdirs() }
        val first = "A".repeat(22) to "List one"
        val second = "B".repeat(22) to "List two"
        fun reopen() = runBlocking { SpotifyLibrary(directory, this) }
        runBlocking {
            SpotifyLibrary(directory, this).replace(listOf(first, second, first.first to "Duplicate", "invalid" to "Invalid"))
        }
        assertEquals(listOf(first, second), reopen().playlists.value)
        runBlocking { SpotifyLibrary(directory, this).replace(emptyList()) }
        assertTrue(reopen().playlists.value.isEmpty())
    }

    @Test
    fun playlistTargetsAreSeparateFromHomeAndRecommendations() {
        val base = "https://open.spotify.com"
        val id = "A".repeat(22)
        assertEquals(null, SpotifyBrowserActivity.targetOf("$base/"))
        assertEquals(null, SpotifyBrowserActivity.targetOf("$base/artist/$id"))
        assertEquals(null, SpotifyBrowserActivity.targetOf("https://accounts.spotify.com/collection"))
        assertEquals(id, SpotifyBrowserActivity.targetOf("$base/intl-en/playlist/$id?si=test"))
        assertEquals(SpotifyBrowserActivity.LIBRARY, SpotifyBrowserActivity.targetOf("$base/collection/playlists"))
        assertEquals(SpotifyBrowserActivity.LIKED, SpotifyBrowserActivity.targetOf("$base/collection/tracks"))
    }

    @Test
    fun homeOnlyPlaysSavedImportsAndDeduplicatesSongsAcrossLists() {
        val song = StoredSong("videoIdTest", title = "First", artist = "Band", artworkUrl = "cover")
        val other = StoredSong("videoIdNext", title = "Second", artist = "Band")
        val saved = Playlist("local", "Playlist", 1, 3, listOf(
            PlaylistEntry("first", 1, song), PlaylistEntry("next", 2, other),
        ), spotifyId = "A".repeat(22))
        val liked = Playlist("likes", "Liked Songs", 2, 4, listOf(PlaylistEntry("repeat", 3, song)), spotifyId = "liked")
        val unrelated = saved.copy(id = "unrelated", spotifyId = null, entries = listOf(
            PlaylistEntry("other", 4, other.copy(id = "outside", title = "Outside")),
        ))
        val feed = SpotifyHome.build(Screens.app().resources, listOf(unrelated, saved, liked),
            listOf(saved.spotifyId!! to saved.title, "B".repeat(22) to "Another playlist"))
        assertEquals(listOf("First", "Second"), feed.songs.map { it.title })
        val shelves = feed.items.filterIsInstance<PageItem.Shelf>()
        assertEquals(feed.songs, shelves.first().cards.map { it.song })
        assertEquals(listOf("likes", "local"), shelves.last().cards.map { (it.target as CardTarget.Kept).key })
        assertEquals("cover", shelves.first().cards.first().art)
        assertFalse(SpotifyChip.CONNECT in feed.items.filterIsInstance<PageItem.Chips>().single().chips)
        val receiver = SpotifyHome.build(Screens.app().resources, listOf(saved), emptyList(), connect = true)
        assertEquals(listOf(SpotifyChip.SHUFFLE, SpotifyChip.IMPORT, SpotifyChip.CONNECT),
            receiver.items.filterIsInstance<PageItem.Chips>().single().chips)
        assertEquals("Another playlist", feed.items.filterIsInstance<PageItem.Tile>().single().card.title)
    }

    @Test
    fun railUsesHeadphonesAndMusicImportSymbols() {
        assertEquals(dev.oneuiproject.oneui.R.drawable.ic_oui_listen_outline, MainTab.YOUTUBE_MUSIC.iconRes)
        assertEquals(dev.oneuiproject.oneui.R.drawable.ic_oui_listen, MainTab.YOUTUBE_MUSIC.openIconRes)
        assertEquals(R.drawable.ic_music_import, MainTab.SPOTIFY.iconRes)
        assertEquals(R.drawable.ic_music_import, MainTab.SPOTIFY.openIconRes)
        assertTrue(Screens.app().getDrawable(MainTab.SPOTIFY.iconRes)!!.intrinsicWidth > 0)
    }

    @Test
    fun protectedMediaPromptIsLimitedToTheSpotifyPlayer() {
        val player = "https://open.spotify.com"
        val media = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
        val mic = PermissionRequest.RESOURCE_AUDIO_CAPTURE
        fun canAsk(host: String, page: String?, vararg resources: String) =
            SpotifyBrowserActivity.canAskForMedia(Uri.parse(host), page, arrayOf(*resources))
        assertTrue(canAsk(player, "$player/collection/tracks", media))
        assertFalse(canAsk(player, null, media))
        assertFalse(canAsk(player, "https://accounts.spotify.com", media))
        assertFalse(canAsk("https://open.spotify.com.example.org", player, media))
        assertFalse(canAsk("http://open.spotify.com", player, media))
        assertFalse(canAsk("$player:8443", player, media))
        assertFalse(canAsk(player, player, media, mic))
        assertFalse(canAsk(player, player, mic))
    }
}
