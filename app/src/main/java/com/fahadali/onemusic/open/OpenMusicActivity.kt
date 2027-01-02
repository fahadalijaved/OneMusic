package com.fahadali.onemusic.open

import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import com.fahadali.onemusic.AppGraph
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.party.PartyInvite
import com.fahadali.onemusic.engine.playback.SpokenRequest
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.SharedLink
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.settings.ListenTogetherFragment
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.engine.spotify.SpotifyLinks
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.spotify.SpotifyTabFragment
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The way in for other apps: an audio file to open, an assistant's "play …", and the Play shortcut. It shows nothing itself: it hands
 * the request to [MusicRequests] and opens the main screen, where Now Playing rises as soon as the song is there. A playlist file is
 * imported instead, and an invitation to listen together goes to that page, which asks before it joins. What is shared from YouTube Music
 * opens its page, or plays if it is a song.
 */
class OpenMusicActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        finish()
    }

    private fun take(intent: Intent) {
        val app = applicationContext
        val graph = app.graph
        val requests = graph.musicRequests
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                val web = uri.scheme.equals("https", ignoreCase = true)
                if (uri.scheme.equals(PartyInvite.APP_SCHEME, ignoreCase = true) || web && PartyInvite.read(uri.toString()) != null) {
                    startActivity(
                        SettingsActivity.intent(this, SettingsActivity.Page.LISTEN_TOGETHER)
                            .putExtra(ListenTogetherFragment.EXTRA_INVITE, uri.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    return
                }
                if (web) return follow(graph, uri.toString())
                // Before anything waits: the right to read the file goes when this screen does.
                requests.keepAccess(uri)
                if (isPlaylist(intent.type ?: contentResolver.getType(uri), uri)) {
                    // Storage and data says how the import went.
                    graph.storageWork.importPlaylists(listOf(uri))
                    startActivity(SettingsActivity.intent(this, SettingsActivity.Page.STORAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                }
                play(graph, { requests.play(uri) }) { app.getString(R.string.open_file_failed) }
            }
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> {
                val request = SpokenRequest.of(intent)
                play(graph, { requests.play(request) }) {
                    val words = intent.getStringExtra(SearchManager.QUERY)?.takeIf { it.isNotBlank() } ?: request.searchText
                    app.getString(R.string.open_nothing_found, words)
                }
            }
            Intent.ACTION_SEND -> return follow(graph, intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
            ACTION_PLAY -> play(graph, { requests.playOn(); true }) { "" }
            else -> return
        }
        openMain()
    }

    private fun openMain() = startActivity(
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    )

    /** Opens what the YouTube Music address in [text] leads to: its page, or the song, which plays. */
    private fun follow(graph: AppGraph, text: String) {
        val app = applicationContext
        SpotifyLinks.extract(text)?.let { url ->
            startActivity(Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, MainTab.SPOTIFY.id)
                .putExtra(SpotifyTabFragment.EXTRA_LINK, url)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            return
        }
        when (val link = SharedLink.of(text)) {
            is SharedLink.Page -> open(link.target)
            is SharedLink.Channel -> {
                // The main screen meanwhile: only YouTube knows whose name it is.
                openMain()
                graph.appScope.launch(Dispatchers.Main) {
                    graph.device.flow(DeviceKeys.ONBOARDING_DONE).first { it }
                    graph.youtube.start()
                    val channel = graph.onlinePages.channel(link.name)
                    if (channel != null) app.open(channel) else Toast.makeText(app, notOpened(graph), Toast.LENGTH_SHORT).show()
                }
            }
            is SharedLink.Song -> {
                play(graph, { graph.musicRequests.playShared(link.videoId) }) { app.getString(notOpened(graph)) }
                openMain()
            }
            SharedLink.Other -> Toast.makeText(app, R.string.open_link_other, Toast.LENGTH_SHORT).show()
            null -> Toast.makeText(app, R.string.open_link_none, Toast.LENGTH_SHORT).show()
        }
    }

    private fun Context.open(target: OnlineTarget) =
        startActivity(OnlineDetailFragment.page(target).intent(this, alone = true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun notOpened(graph: AppGraph) = if (graph.runtime.network.value == NetworkState.OFFLINE) R.string.ytm_offline_title else R.string.open_link_failed

    /** Runs [start] in the app's scope (this screen is gone by then); Now Playing opens once it plays, else [failure] is said. */
    private fun play(graph: AppGraph, start: suspend () -> Boolean, failure: () -> String) {
        val app = applicationContext
        graph.appScope.launch(Dispatchers.Main) {
            // The first run's pages come before anything plays.
            graph.device.flow(DeviceKeys.ONBOARDING_DONE).first { it }
            if (start()) graph.askForPlayer() else Toast.makeText(app, failure(), Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        /** The app icon's Play shortcut. */
        const val ACTION_PLAY = "com.fahadali.onemusic.action.PLAY"

        /** Playlists are audio to Android ("audio/x-mpegurl"), but they are imported, not played. */
        internal fun isPlaylist(type: String?, uri: Uri): Boolean =
            type?.contains("mpegurl", ignoreCase = true) == true ||
                uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase() in setOf("m3u", "m3u8", "smpl")

        fun play(context: Context): Intent = Intent(context, OpenMusicActivity::class.java).setAction(ACTION_PLAY)
    }
}
