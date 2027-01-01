package com.fahadali.onemusic.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.core.content.IntentCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.account.YouTubeAccountFragment
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.library.smart.SmartPlaylistFragment
import com.fahadali.onemusic.ui.sound.DacFragment
import com.fahadali.onemusic.ui.sound.SoundFragment
import com.fahadali.onemusic.ui.spotify.SpotifySettingsFragment
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * The settings pages: Settings itself and the pages under it (About, Credits, Third-party licences, one licence's text). One
 * [Page] per Activity, chosen by [EXTRA_PAGE]; each opens with [SubPages.open], so as a pop-over on a large screen.
 */
class SettingsActivity : SubPageActivity() {

    /** A page that may be in the middle of something it would lose by being opened anew. */
    interface Busy {
        val isBusy: Boolean
    }

    private val shown: Fragment? get() = supportFragmentManager.findFragmentById(R.id.settings_page)

    override val canReopen: Boolean get() = (shown as? Busy)?.isBusy != true

    /** The pages. The name travels in the Intent: entries may be added anywhere but never renamed. */
    enum class Page(@param:StringRes val titleRes: Int, val create: () -> Fragment) {
        SETTINGS(R.string.settings_title, ::SettingsHomeFragment),
        PLAYBACK(R.string.settings_group_playback, ::SettingsFragment),
        AUDIO(R.string.settings_group_audio, ::SettingsFragment),
        PLAYER(R.string.settings_group_player, ::SettingsFragment),
        PLAYLISTS(R.string.settings_group_playlists, ::QueueSettingsFragment),
        DISPLAY(R.string.settings_group_look, ::SettingsFragment),
        NOTIFICATIONS_UPDATES(R.string.settings_group_general, ::SettingsFragment),
        ABOUT(R.string.settings_about, ::AboutFragment),
        UPDATE(R.string.update_title, ::UpdateFragment),
        UPDATE_AUTO(R.string.update_auto, ::UpdateAutoFragment),
        UPDATE_LAST(R.string.update_last, ::UpdateLastFragment),
        REPORT(R.string.report_title, ::ReportFragment),
        REPORT_TEXT(R.string.report_view, ::ReportTextFragment),
        CREDITS(R.string.about_credits, ::CreditsFragment),
        LICENCES(R.string.about_open_source, ::LicencesFragment),
        LICENCE_TEXT(R.string.about_licence, ::LicenceTextFragment),
        QUEUE(R.string.settings_queue, ::QueueSettingsFragment),
        SLEEP_TIMER(R.string.settings_sleep_timer, ::SleepTimerFragment),
        STORAGE(R.string.settings_storage, ::StorageFragment),
        YOUTUBE_ACCOUNT(R.string.tab_youtube_music, ::YouTubeAccountFragment),
        SPOTIFY(R.string.spotify_tab, ::SpotifySettingsFragment),
        SCROBBLING(R.string.scrobble_title, ::ScrobbleFragment),
        LISTEN_TOGETHER(R.string.listen_together_title, ::ListenTogetherFragment),
        AUDIO_QUALITY(R.string.settings_audio_quality, ::AudioQualityFragment),
        SOUND(R.string.sound_title, ::SoundFragment),
        DAC(R.string.dac_title, ::DacFragment),
        DOWNLOADS(R.string.settings_downloads, ::DownloadsSettingsFragment),
        SMART_DOWNLOADS(R.string.smart_downloads, ::SmartDownloadsSettingsFragment),
        LYRICS(R.string.settings_lyrics, ::LyricsSettingsFragment),
        LYRICS_SOURCES(R.string.lyrics_settings_sources, ::LyricsSourcesFragment),
        SMART_PLAYLIST(R.string.smart_new, ::SmartPlaylistFragment),
    }

    val page: Page
        get() = when (val name = intent.getStringExtra(EXTRA_PAGE)) {
            "PLAYER_OPTIONS" -> Page.PLAYER // A window opened before the two player pages were combined.
            else -> Page.entries.firstOrNull { it.name == name } ?: Page.SETTINGS
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        // A page of its own kind: no groups on it, so no other colour behind them.
        if (page == Page.UPDATE) theme.applyStyle(R.style.Theme_OneMusic_Flat, true)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<ToolbarLayout>(R.id.settings_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setTitle(intent.getStringExtra(EXTRA_TITLE) ?: getString(page.titleRes))
            intent.getStringExtra(EXTRA_SUBTITLE)?.let(::setSubtitle)
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (opensWindow) showNavigationButtonAsBack = false
        }
        if (savedInstanceState == null) {
            val opened = page.create().apply {
                arguments = intent.extras?.apply { remove(EXTRA_STATE) }
                setInitialSavedState(IntentCompat.getParcelableExtra(intent, EXTRA_STATE, Fragment.SavedState::class.java))
            }
            supportFragmentManager.beginTransaction().replace(R.id.settings_page, opened).commit()
        }
    }

    /** Folded or unfolded, the page opens again in its other form: where it was, and with what was chosen on it. */
    override fun onReopen() {
        intent.putExtra(EXTRA_STATE, shown?.let(supportFragmentManager::saveFragmentInstanceState))
        val list = findViewById<RecyclerView>(androidx.preference.R.id.recycler_view) ?: return
        val rows = list.layoutManager as? LinearLayoutManager ?: return
        val first = rows.findFirstVisibleItemPosition()
        if (first > 0) intent.putExtra(EXTRA_PLACE, intArrayOf(first, (rows.findViewByPosition(first)?.top ?: list.paddingTop) - list.paddingTop)) else intent.removeExtra(EXTRA_PLACE)
    }

    companion object {
        /** Where the page was scrolled to as it closed to open in its other form. */
        const val EXTRA_PLACE = "com.fahadali.onemusic.extra.SETTINGS_PLACE"
        private const val EXTRA_STATE = "com.fahadali.onemusic.extra.SETTINGS_STATE"
        const val EXTRA_PAGE = "com.fahadali.onemusic.extra.SETTINGS_PAGE"

        /** A title other than the page's own: a licence page is titled with the licence's name. */
        const val EXTRA_TITLE = "com.fahadali.onemusic.extra.SETTINGS_TITLE"

        /** A subtitle: the library a licence page's text applies to. */
        const val EXTRA_SUBTITLE = "com.fahadali.onemusic.extra.SETTINGS_SUBTITLE"

        fun intent(context: Context, page: Page): Intent =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_PAGE, page.name)

        fun open(activity: Activity, page: Page, place: SubPages.Place? = null, extras: Intent.() -> Unit = {}) =
            SubPages.open(activity, intent(activity, page).apply(extras), place)
    }
}
