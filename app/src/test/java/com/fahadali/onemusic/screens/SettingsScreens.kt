package com.fahadali.onemusic.screens

import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.update.AppUpdates
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.party.FakeSession
import com.fahadali.onemusic.ui.settings.FakeSongCache
import com.fahadali.onemusic.ui.settings.LicenceTextFragment
import com.fahadali.onemusic.ui.settings.ListenTogetherFragment
import com.fahadali.onemusic.ui.settings.ScanInviteActivity
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import com.fahadali.onemusic.update.UpdateCenter
import com.fahadali.onemusic.update.UpdateCenter.State
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.CompletableDeferred
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.robolectric.shadows.ShadowDialog

/** The settings pages, shared by the phone, dark and unfolded picture classes. */
object SettingsScreens {

    /** Where on a long page the picture is taken. */
    enum class At { TOP, ONE_SCREEN_DOWN, END }

    fun page(
        name: String,
        page: Page,
        at: At = At.TOP,
        extras: Intent.() -> Unit = {},
        cache: FakeSongCache = FakeSongCache(CACHED_BYTES),
        before: () -> Unit = {},
        step: (SettingsActivity) -> Unit = {},
    ) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        // The song cache rows show a fixed size.
        Screens.app().graph.songCacheWork = cache.work()
        before()
        val intent = Screens.opened(SettingsActivity.intent(Screens.app(), page)).apply(extras)
        ActivityScenario.launch<SettingsActivity>(intent).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1500)
                val list = a.findViewById<RecyclerView>(androidx.preference.R.id.recycler_view)
                when (at) {
                    At.TOP -> Unit
                    At.ONE_SCREEN_DOWN -> list.scrollBy(0, list.height - list.height / 5)
                    At.END -> list.scrollToPosition((list.adapter?.itemCount ?: 1) - 1)
                }
                if (at != At.TOP) Screens.settle(800)
                step(a)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    /** What the stand-in song cache holds: about 1.2 GB. */
    private const val CACHED_BYTES = 640_000_000L

    fun settings() = page("settings", Page.SETTINGS)
    fun settingsMiddle() = page("settings-2", Page.SETTINGS, At.ONE_SCREEN_DOWN)
    fun settingsEnd() = page("settings-3", Page.SETTINGS, At.END)
    /** The equalizer on, with Rock's curve. */
    fun sound() = page("settings-sound", Page.SOUND, before = {
        val settings = Screens.app().graph.settings
        settings[com.fahadali.onemusic.engine.settings.Keys.SOUND_ON] = true
        settings[com.fahadali.onemusic.engine.settings.Keys.SOUND_PRESET] = com.fahadali.onemusic.engine.sound.SoundPreset.ROCK.word
        settings[com.fahadali.onemusic.engine.settings.Keys.SOUND_BASS] = 3
    })
    /** While the music plays on a TV, the page says it is not for that. */
    fun soundOnTv() = page("settings-sound-tv", Page.SOUND, before = {
        NowPlayingScreens.tvs(com.fahadali.onemusic.engine.cast.CastState.There(NowPlayingScreens.TV, waiting = false))
    }) { a ->
        val says = a.getString(com.fahadali.onemusic.R.string.sound_away, NowPlayingScreens.TV.name)
        org.junit.Assert.assertTrue(says in Screens.texts(a.window.decorView))
    }
    fun soundEnd() = page("settings-sound-2", Page.SOUND, At.END)
    fun queueSettings() = page("settings-queue", Page.QUEUE)
    fun storage() = page("settings-storage", Page.STORAGE)
    fun storagePlaylistFiles() = page("settings-storage-2", Page.STORAGE, At.ONE_SCREEN_DOWN)
    fun playlistsImported() = page("settings-playlists-imported", Page.STORAGE, At.ONE_SCREEN_DOWN, before = { LibraryScreens.seedSongs() }, step = { importFiles() })

    /** Imports two playlist files and one that is none, as picked in the file picker. */
    private fun importFiles() {
        val app = Screens.app()
        val files = listOf(
            "Road trip.m3u8" to LibraryScreens.songs().take(3).joinToString("\n", "#EXTM3U\n") { "#EXTINF:200,${it.artist} - ${it.title}\n${it.localPath}" } +
                "\n#EXTINF:180,Somebody - Not here\n/x/not here.mp3\n",
            "Gym.m3u" to "#EXTM3U\n#EXTINF:200,${LibraryScreens.songs()[3].artist} - ${LibraryScreens.songs()[3].title}\nmoved.mp3\n",
            "notes.txt" to "milk\neggs\n",
        ).map { (name, text) -> java.io.File(app.cacheDir, name).apply { writeText(text) } }
        app.graph.storageWork.importPlaylists(files.map(android.net.Uri::fromFile))
        Screens.settle(2500)
    }

    fun storageCacheLimit() = page("settings-storage-cache-limit", Page.STORAGE, step = { a -> click(a, "cache_limit") })
    fun storageClearConfirm() = page("settings-storage-clear-confirm", Page.STORAGE, step = { a -> click(a, "cache_clear") })
    fun storageClearing() = page(
        "settings-storage-clearing",
        Page.STORAGE,
        cache = FakeSongCache(CACHED_BYTES).apply { gate = CompletableDeferred() },
        step = { a ->
            click(a, "cache_clear")
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            Screens.settle(600)
        },
    )
    fun audioQuality() = page("settings-audio-quality", Page.AUDIO_QUALITY)
    fun lyrics() = page("settings-lyrics", Page.LYRICS)
    fun lyricsSources() = page("settings-lyrics-sources", Page.LYRICS_SOURCES)
    fun audioQualityEnd() = page("settings-audio-quality-2", Page.AUDIO_QUALITY, At.END)

    /** Half an hour running. */
    fun sleepTimer() = page("settings-sleep-timer", Page.SLEEP_TIMER, before = { Screens.app().graph.sleepTimer.start(30) })
    fun sleepTimerLength() = page("settings-sleep-timer-length", Page.SLEEP_TIMER, step = { a -> click(a, "sleep_custom") })
    fun audioQualityPremium() = page("settings-audio-quality-premium", Page.AUDIO_QUALITY, step = {
        Screens.app().graph.settings[Keys.PREMIUM_AUDIO] = true
        Screens.settle(300)
    })

    /** The app's own server, and another one with a name; then the host's session and a guest's. */
    fun togetherNoServer() = page("together-no-server", Page.LISTEN_TOGETHER)
    fun togetherNone() = page("together-none", Page.LISTEN_TOGETHER, before = {
        Screens.app().graph.settings[Keys.PARTY_SERVER] = "music.example.com"
        Screens.app().graph.settings[Keys.PARTY_NAME] = "Sara"
    })
    fun togetherJoin() = page("together-join", Page.LISTEN_TOGETHER, before = {
        Screens.app().graph.settings[Keys.PARTY_SERVER] = "music.example.com"
        Screens.app().graph.settings[Keys.PARTY_NAME] = "Sara"
    }, step = { a -> click(a, "join") })
    fun togetherHost() = page("together-host", Page.LISTEN_TOGETHER, before = { FakeSession.of("Sara", "Omar", "Lina", away = 1, lost = 2) })
    fun togetherAlone() = page("together-alone", Page.LISTEN_TOGETHER, before = { FakeSession.of("Sara") })
    fun togetherGuest() = page("together-guest", Page.LISTEN_TOGETHER, before = { FakeSession.of("Omar", "Sara", you = 1, locked = true, away = 1) })

    /** A link opened while in another session. */
    fun togetherInvited() = page(
        "together-invited", Page.LISTEN_TOGETHER, before = { FakeSession.of("Sara", "Omar") },
        extras = { putExtra(ListenTogetherFragment.EXTRA_INVITE, "https://music.example.com/join/P4R8TW") },
    )

    /** The camera's page, without a camera's picture. */
    fun togetherScan() {
        Screens.prepare()
        ActivityScenario.launch(ScanInviteActivity::class.java).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(600)
                a.findViewById<TextView>(R.id.scan_guide).setText(R.string.listen_together_scan_guide)
                a.findViewById<View>(R.id.scan_camera).setBackgroundColor(Color.rgb(120, 128, 136))
                Screens.shot(a, "together-scan")
            }
        }
    }

    /** Taps the row [key] of the page showing, and lets what it opens settle. */
    private fun click(a: SettingsActivity, key: String) {
        val f = a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat
        f.findPreference<Preference>(key)!!.performClick()
        Screens.settle(600)
    }

    fun report() = page("settings-report", Page.REPORT)
    fun reportText() = page("settings-report-text", Page.REPORT_TEXT)
    fun smartPlaylist() = page("smart-playlist", Page.SMART_PLAYLIST, before = { LibraryScreens.seedSongs() })
    fun smartPlaylistEnd() = page("smart-playlist-2", Page.SMART_PLAYLIST, At.END, before = { LibraryScreens.seedSongs() })
    fun smartPlaylistChoice() = page("smart-playlist-choice", Page.SMART_PLAYLIST, before = { LibraryScreens.seedSongs() }, step = { a -> click(a, "smart_plays") })
    fun about() = page("about", Page.ABOUT, before = { answerGitHub("v" + BuildConfig.VERSION_NAME) })
    fun aboutNewer() = page("about-newer", Page.ABOUT, before = { answerGitHub("v9.1.0") })
    fun aboutOffline() = page("about-offline", Page.ABOUT, before = { answerGitHub(null) })

    /** Opened, before anything is looked for. */
    fun updateOpened() = page("update-opened", Page.UPDATE, before = {
        answerGitHub("v" + BuildConfig.VERSION_NAME)
        Screens.app().graph.device[DeviceKeys.UPDATE_LOOKED] = 1_767_175_260_000L
    })
    fun updateLooking() = page("update-looking", Page.UPDATE, before = { answerGitHub(null, waits = true) }, step = ::look)
    fun updateNewest() = page("update-newest", Page.UPDATE, before = { answerGitHub("v" + BuildConfig.VERSION_NAME) }, step = ::look)
    fun updateOffline() = page("update-offline", Page.UPDATE, before = { answerGitHub(null) }, step = ::look)
    fun updateAuto() = page("update-auto", Page.UPDATE_AUTO)
    fun updateMenu() = page("update-menu", Page.UPDATE, before = { answerGitHub("v" + BuildConfig.VERSION_NAME) }, step = { a ->
        a.findViewById<ToolbarLayout>(R.id.settings_frame).toolbar.showOverflowMenu()
        Screens.settle(600)
    })
    fun updateLast() = page("update-last", Page.UPDATE_LAST, before = {
        answerGitHub("v" + BuildConfig.VERSION_NAME)
        Screens.app().graph.device[DeviceKeys.UPDATE_LOOKED] = 1_767_175_260_000L
    })
    fun updateLastOffline() = page("update-last-offline", Page.UPDATE_LAST, before = { UpdateCenter.notesFolder(Screens.app()).deleteRecursively(); answerGitHub(null) })
    fun updateLastTest() = page("update-last-test", Page.UPDATE_LAST, before = { UpdateCenter.notesFolder(Screens.app()).deleteRecursively(); answerGitHub(null, refused = 404) })
    fun updateNewer() = page("update-newer", Page.UPDATE, before = { knowNewer() })
    fun updateFetching() = page("update-fetching", Page.UPDATE, before = { knowNewer() }, step = { update(State.Fetching(newest(), 0.62f)) })
    fun updateReady() = page("update-ready", Page.UPDATE, before = { knowNewer() }, step = { update(State.Ready(newest())) })
    fun updateInstalling() = page("update-installing", Page.UPDATE, before = { knowNewer() }, step = { update(State.Installing(newest())) })
    fun updateFailed() = page("update-failed", Page.UPDATE, before = { knowNewer() }, step = { update(State.Failed(newest(), UpdateCenter.Why.DOWNLOAD)) })

    fun updateRefused() = page("update-refused", Page.UPDATE, before = { knowNewer() }, step = { update(State.Failed(newest(), UpdateCenter.Why.INSTALL)) })
    fun updateOtherKey() = page("update-other-key", Page.UPDATE, before = { knowNewer() }, step = { update(State.Failed(newest(), UpdateCenter.Why.OTHER_KEY)) })

    private fun newest() = (Screens.app().graph.updates.state.value as State.Newer).update

    /** Found before the page was opened. */
    private fun knowNewer() {
        answerGitHub("v9.1.0")
        Screens.app().graph.updates.look()
        Screens.settle(300)
    }

    /** Check for updates, and what comes of it. */
    private fun look(activity: Activity) {
        activity.findViewById<View>(R.id.update_yes).performClick()
        Screens.settle(2_500)
    }

    private fun update(state: State) {
        Screens.app().graph.updates.showForPicture(state)
        Screens.settle(300)
    }

    /** The releases page's answer: the newest version is [tag]; null: no answer, or none yet ([waits]). */
    private fun answerGitHub(tag: String?, waits: Boolean = false, refused: Int = 503) {
        val notes = "**Added**\\n- Playlists that fill themselves by your rules, and are never out of date\\n- Alerts for new releases\\n\\n**Fixed**\\n- A faster start"
        val body = """{"tag_name":"$tag","body":"$notes",
            "assets":[{"name":"OneMusic.apk","browser_download_url":"${AppUpdates.FILES}$tag/OneMusic.apk","size":17196646}]}"""
        Screens.app().graph.settings[Keys.UPDATE_ON_WIFI] = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            if (waits) Thread.sleep(30_000)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (tag == null) refused else 200).message("")
                .body(body.toResponseBody()).build()
        }.build()
        val graph = Screens.app().graph
        graph.updates = UpdateCenter(Screens.app(), graph.appScope, graph.settings, graph.device, AppUpdates(http, BuildConfig.VERSION_NAME), network = { NetworkState.UNMETERED })
    }

    fun credits() = page("credits", Page.CREDITS)
    fun creditsEnd() = page("credits-2", Page.CREDITS, At.END)
    fun licences() = page("licences", Page.LICENCES)
    fun licencesEnd() = page("licences-2", Page.LICENCES, At.END)
    fun licenceText() = page("licence-apache", Page.LICENCE_TEXT, extras = {
        putExtra(SettingsActivity.EXTRA_TITLE, "Apache License 2.0")
        putExtra(SettingsActivity.EXTRA_SUBTITLE, "AndroidX")
        putExtra(LicenceTextFragment.EXTRA_TEXT, "Apache-2.0.txt")
    })
}
