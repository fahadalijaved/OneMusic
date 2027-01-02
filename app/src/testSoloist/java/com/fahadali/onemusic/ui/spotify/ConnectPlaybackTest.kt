package com.fahadali.onemusic.ui.spotify

import android.content.Intent
import android.view.View
import android.widget.RadioButton
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.spotify.SpotifyAutoImport
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.lyrics.FakeLyrics
import com.fahadali.onemusic.ui.player.lyrics.LyricsContent
import com.fahadali.onemusic.ui.player.lyrics.LyricsViewModel
import com.fahadali.onemusic.ui.player.now.ConnectQueueSheet
import com.fahadali.onemusic.ui.player.now.OutputSheet
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.spotify.PlayerSources.Command
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ConnectPlaybackTest {
    private val track = ConnectPlayer().event(JSONObject("""{
        "type":"playback_state","status":"playing","is_active":true,
        "position":{"position_ms":5000,"timestamp_ms":19000},
        "item":{"uri":"spotify:track:demo","decorations":{
            "identity":{"name":"Demo track"},"playback":{"duration_ms":120000},
            "creators":[{"entity":{"decorations":{"identity":{"name":"Demo artist"}}}}],
            "visual_identity":{"cover":[{"size":"small","url":"https://example.org/s"},{"size":"large","url":"https://example.org/l"}]}
        }}
    }"""), now = 1000, wallTime = 20000)
    private val commands = mutableListOf<Pair<Command, Long>>()
    private fun publish(value: ConnectPlayer) = PlayerSources.receive(value) { action, ms -> commands.add(action to ms) }

    @After fun reset() = PlayerSources.disconnect()

    @Test fun playheadAndSourceHandoff() {
        assertEquals("Demo artist", track.artist)
        assertEquals("https://example.org/l", track.cover)
        assertEquals(120000L, track.position.durationMs)
        assertEquals(7000L, track.position.positionAt(2000))
        publish(track.copy(active = false))
        assertNull(PlayerSources.spotify.value)
        publish(track)
        assertTrue(PlayerSources.playPause())
        val paused = track.event(JSONObject("""{"type":"playback_changed","status":"paused"}"""), now = 2000)
        publish(paused)
        assertEquals(7000L, paused.position.positionAt(8000))
        assertEquals("Demo track", PlayerSources.spotify.value?.title)
        PlayerSources.playPause()
        PlayerSources.command(Command.SEEK, 22_000)
        assertEquals(listOf(Command.PAUSE to 0L, Command.PLAY to 0L, Command.SEEK to 22_000L), commands)
        publish(track)
        PlayerSources.youtube()
        publish(track)
        assertNull(PlayerSources.spotify.value)
        publish(paused)
        publish(track)
        assertEquals(track, PlayerSources.spotify.value)
        publish(track.copy(active = false))
        assertFalse(PlayerSources.playPause())
    }

    @Test fun positionSyncTrackChangeAndStop() {
        val seek = track.event(JSONObject("""{"type":"position_sync","position":{"position_ms":22000}}"""), now = 3000)
        assertEquals(22500L, seek.position.positionAt(3500))
        assertEquals(track.cover, seek.cover)
        assertTrue(seek.position.jumps > track.position.jumps)
        val next = seek.event(JSONObject("""{"type":"track_changed","item":{"uri":"spotify:track:other",
            "decorations":{"identity":{"name":"Next"}}}}"""), now = 4000)
        assertEquals("Next", next.title)
        assertNull(next.cover)
        assertEquals(0L, next.position.positionMs)
        publish(next)
        publish(next.event(JSONObject("""{"type":"playback_changed","status":"stopped"}""")))
        assertNull(PlayerSources.spotify.value)
    }

    @Test fun modesQueueAndLyricsFollowConnect() = runBlocking {
        val mode = track.event(JSONObject("""{"type":"options_changed","options":{"shuffle":true,"repeat":"context"}}"""))
        assertTrue(mode.shuffle)
        assertEquals(Player.REPEAT_MODE_ALL, mode.repeatMode)
        assertFalse(mode.modeCommands(Command.SHUFFLE).single().getBoolean("enabled"))
        val repeat = mode.modeCommands(Command.REPEAT)
        assertEquals(listOf("set_repeat_context", "set_repeat_track"), repeat.map { it.getString("command") })
        assertEquals(listOf(false, true), repeat.map { it.getBoolean("enabled") })
        val next = mode.event(JSONObject("""{"type":"queue_changed","upcoming":[{"item":{
            "decorations":{"identity":{"name":"Up next"}}}}]}"""))
        assertEquals("Up next", next.upcoming.single().title)
        assertEquals(mode.title, next.title)
        assertNull(LyricsTrack.of(track.lyricsSong()).videoId)
        val song = Song("abcdefghijk", track.title, track.artist, null, "2:00")
        val target = TrackMatcher.Target(track.title, track.artist, 120)
        val match = SpotifyAutoImport.match(target) { listOf(song.copy(title = "Demo track (Remix)"), song) }
        assertEquals(song, match)
        assertNull(SpotifyAutoImport.match(target) { listOf(song.copy(durationText = "5:32")) })
        val matched = track.copy(match = match)
        assertEquals(song.videoId, LyricsTrack.of(matched.lyricsSong()).videoId)
        assertNull(matched.event(JSONObject("""{"type":"track_changed","item":{"uri":"spotify:track:another"}}""")).match)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun bothPlayersFollowReceiverAndPreserveLocalQueue() {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1, playing = false)
        FakeLyrics(Screens.app().graph).install().answers[LyricsSource.LRCLIB] =
            listOf(LyricLine(0, "First test line"), LyricLine(5_000, "Second test line"))
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                Screens.systemBars(activity)
                val mini = activity.findViewById<MiniPlayerView>(R.id.mini_player)
                assertTrue(Screens.settleUntil { !mini.state.idle })
                val local = mini.state.title
                val queue = activity.graph.playbackClient.snapshot.value.queue
                activity.panel.expand(animate = false)
                publish(track.copy(cover = null))
                assertTrue(Screens.settleUntil { mini.state.spotify && activity.panel.page.state.spotify })
                assertEquals("Demo track", mini.state.title)
                val miniTitle = mini.findViewById<TextView>(R.id.mini_title)
                val badge = mini.findViewById<View>(R.id.mini_spotify_badge)
                assertEquals(View.VISIBLE, badge.visibility)
                assertNull(miniTitle.compoundDrawablesRelative[0])
                assertEquals("Demo artist", activity.panel.page.state.song?.artist)
                val sheet = activity.panel.sheet
                for (id in listOf(R.id.np_queue, R.id.np_lyrics, R.id.np_favourite, R.id.np_add, R.id.np_shuffle, R.id.np_repeat)) {
                    assertEquals(View.VISIBLE, sheet.findViewById<View>(id).visibility)
                }
                assertFalse(sheet.findViewById<View>(R.id.np_favourite).isEnabled)
                val paused = track.copy(cover = null, playing = false, position = track.position.copy(playing = false))
                publish(paused)
                val lyrics = ViewModelProvider(activity, LyricsViewModel.Factory)[LyricsViewModel::class.java]
                sheet.findViewById<View>(R.id.np_lyrics).performClick()
                assertTrue(Screens.settleUntil { lyrics.ui.value.track?.mediaId == track.uri && lyrics.ui.value.content is LyricsContent.Lines })
                publish(paused.copy(match = Song("abcdefghijk", track.title, track.artist, null),
                    upcoming = listOf(ConnectEntry("Next test track", "Other artist", null))))
                assertTrue(Screens.settleUntil { lyrics.ui.value.track?.videoId == "abcdefghijk" && lyrics.ui.value.content is LyricsContent.Lines })
                assertEquals(120_000L, lyrics.ui.value.track?.durationMs)
                sheet.findViewById<View>(R.id.np_lyrics).performClick()
                sheet.findViewById<View>(R.id.np_queue).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                val upNext = activity.supportFragmentManager.fragments.filterIsInstance<ConnectQueueSheet>().single()
                assertTrue(Screens.settleUntil { upNext.requireView().findViewById<TextView>(R.id.queue_title)?.text == "Next test track" })
                upNext.dismissNow()
                publish(track.copy(cover = null, match = Song("abcdefghijk", track.title, track.artist, null)))
                assertTrue(Screens.settleUntil { sheet.findViewById<View>(R.id.np_favourite).isEnabled })
                sheet.findViewById<View>(R.id.np_shuffle).performClick()
                sheet.findViewById<View>(R.id.np_repeat).performClick()
                sheet.findViewById<View>(R.id.np_next).performClick()
                sheet.findViewById<View>(R.id.np_previous).performClick()
                sheet.findViewById<View>(R.id.np_play).performClick()
                assertTrue(Screens.settleUntil { commands.size == 5 })
                assertEquals(listOf(Command.SHUFFLE, Command.REPEAT, Command.NEXT, Command.PREVIOUS, Command.PAUSE), commands.map { it.first })
                val source = sheet.findViewById<View>(R.id.np_connect_source)
                assertTrue(source.isShown)
                assertTrue(source.performClick())
                activity.supportFragmentManager.executePendingTransactions()
                val output = activity.supportFragmentManager.findFragmentByTag(OutputSheet.TAG)!!.requireView()
                val spotify = output.findViewById<View>(R.id.source_spotify)
                assertTrue(Screens.settleUntil { spotify.findViewById<RadioButton>(R.id.output_check).isChecked })
                output.findViewById<View>(R.id.source_youtube).performClick()
                assertTrue(Screens.settleUntil { !mini.state.spotify && !activity.panel.page.state.spotify })
                assertFalse(source.isShown)
                assertEquals(View.GONE, badge.visibility)
                assertEquals(local, mini.state.title)
                assertEquals(queue, activity.graph.playbackClient.snapshot.value.queue)
            }
        }
    }
}
