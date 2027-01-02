package com.fahadali.onemusic.widget

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The playback service's side of the widgets: it draws them when the song, play / pause or the queue change, draws nothing when no
 * widget is on the home screen, and leaves them paused when it stops; the home screen's widgets get the update through
 * AppWidgetManager.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class WidgetFeatureTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val player: ExoPlayer = ExoPlayer.Builder(app).setLooper(Looper.getMainLooper()).setMediaSourceFactory(Waiting).build()
    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 8)

    private val host = object : ServiceHost {
        override val context: Context get() = app
        override val settings: SettingsStore get() = app.graph.settings
        override val runtime: RuntimeState get() = app.graph.runtime
        override val scope: CoroutineScope get() = this@WidgetFeatureTest.scope
        override val player: ExoPlayer get() = this@WidgetFeatureTest.player
        override val sessionPlayer: Player get() = this@WidgetFeatureTest.player
        override val events: SharedFlow<PlaybackEvent> get() = this@WidgetFeatureTest.events
    }

    /** Songs that keep loading, as over a slow connection: the player is on without a file to read. */
    private object Waiting : MediaSource.Factory {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource = object : BaseMediaSource() {
            override fun prepareSourceInternal(mediaTransferListener: TransferListener?) = Unit
            override fun releaseSourceInternal() = Unit
            override fun getMediaItem() = mediaItem
            override fun maybeThrowSourceInfoRefreshError() = Unit
            override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod = error("never loaded")
            override fun releasePeriod(mediaPeriod: MediaPeriod) = Unit
        }

        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
    }

    private class Record(var widgets: Boolean, var progress: Boolean = true) : WidgetFeature.Sink {
        val published = ArrayList<NowPlaying>()
        override fun hasWidgets() = widgets
        override fun showsProgress() = progress
        override suspend fun publish(state: NowPlaying) {
            published += state
        }

        override fun publishNow(state: NowPlaying) {
            published += state
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(WidgetFeature.COALESCE_MS * 2))

    private fun song(id: String, title: String) = MediaItem.Builder()
        .setMediaId(id)
        .setUri("content://media/external/audio/media/$id")
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist("Artist $id").build())
        .build()

    @After
    fun tearDown() {
        scope.cancel()
        player.release()
    }

    /** Skipping on while a song's cover is still loading: the next one is drawn without waiting for it. */
    @Test
    fun aSkippedSongHoldsNothingUp() {
        val begun = ArrayList<String>()
        val sink = object : WidgetFeature.Sink {
            override fun hasWidgets() = true
            override fun showsProgress() = false
            override suspend fun publish(state: NowPlaying) {
                begun += state.title
                if (state.title == "Second") kotlinx.coroutines.delay(60_000)
            }

            override fun publishNow(state: NowPlaying) = Unit
        }
        WidgetFeature(sink).onAttach(host)
        player.setMediaItems(listOf(song("a", "First"), song("b", "Second"), song("c", "Third")))
        idle()
        player.seekToNext()
        idle()
        assertEquals("Second", begun.last())
        player.seekToNext()
        idle()
        assertEquals("Third", begun.last())
    }

    @Test
    fun aNewSongAndPlayOrPauseRedrawTheWidgets() {
        val sink = Record(widgets = true)
        val feature = WidgetFeature(sink)
        feature.onAttach(host)
        idle()
        assertEquals(NowPlaying.EMPTY, sink.published.last())

        player.setMediaItems(listOf(song("a", "First"), song("b", "Second"), song("c", "Third")))
        idle()
        val first = sink.published.last()
        assertEquals("First", first.title)
        assertEquals("Artist a", first.artist)
        assertTrue(first.hasNext)
        assertEquals(listOf("Second", "Third"), first.upNext.map { it.title })

        player.prepare()
        player.playWhenReady = true
        idle()
        assertTrue(sink.published.last().playing)

        player.seekToNextMediaItem()
        idle()
        assertEquals("Second", sink.published.last().title)

        // Changes close together are drawn once.
        val before = sink.published.size
        player.playWhenReady = false
        player.playWhenReady = true
        player.playWhenReady = false
        idle()
        assertEquals(before + 1, sink.published.size)
        assertFalse(sink.published.last().playing)

        feature.onDetach()
    }

    @Test
    fun noWidgetsNoWork() {
        val sink = Record(widgets = false)
        val feature = WidgetFeature(sink)
        feature.onAttach(host)
        player.setMediaItem(song("a", "First"))
        player.playWhenReady = true
        events.tryEmit(PlaybackEvent.Tick)
        idle()
        feature.onDetach()
        assertTrue(sink.published.isEmpty())
    }

    @Test
    fun theProgressTickRedrawsOnlyWidgetsThatShowProgress() {
        val sink = Record(widgets = true, progress = false)
        val feature = WidgetFeature(sink)
        player.setMediaItem(song("a", "First"))
        feature.onAttach(host)
        idle()
        val before = sink.published.size
        events.tryEmit(PlaybackEvent.Tick)
        idle()
        assertEquals(before, sink.published.size)
        sink.progress = true
        events.tryEmit(PlaybackEvent.Tick)
        idle()
        assertEquals(before + 1, sink.published.size)
        feature.onDetach()
    }

    @Test
    fun stoppingTheServiceLeavesTheWidgetsPaused() {
        val sink = Record(widgets = true)
        val feature = WidgetFeature(sink)
        feature.onAttach(host)
        player.setMediaItem(song("a", "First"))
        player.prepare()
        player.playWhenReady = true
        idle()
        assertTrue(sink.published.last().playing)
        feature.onDetach()
        assertEquals("First", sink.published.last().title)
        assertFalse(sink.published.last().playing)
    }

    /** After a song that can't go on the player has stopped, though it was never paused: the widgets offer Play. */
    @Test
    fun aPlayerThatStoppedShowsPlay() {
        val sink = Record(widgets = true)
        val feature = WidgetFeature(sink)
        feature.onAttach(host)
        player.setMediaItem(song("a", "First"))
        player.prepare()
        player.playWhenReady = true
        idle()
        assertTrue(sink.published.last().playing)
        player.stop()
        idle()
        assertTrue(player.playWhenReady)
        assertFalse(sink.published.last().playing)
        feature.onDetach()
    }

    @Test
    fun theHomeScreensWidgetsGetTheUpdateThroughAppWidgetManager() {
        val widgets = shadowOf(android.appwidget.AppWidgetManager.getInstance(app))
        val sink = WidgetFeature.HomeScreen(app)
        assertFalse(sink.hasWidgets())
        // Nothing on the home screen: publishing stores the song for later and draws nothing.
        sink.publishNow(WidgetSamples.paused)
        assertEquals("Golden Hour Drive", WidgetStore.nowPlaying(app).title)

        val id = widgets.createWidget(WideMusicWidget::class.java, R.layout.widget_music_wide)
        idle()
        assertTrue(sink.hasWidgets())
        sink.publishNow(WidgetSamples.playing.copy(title = "Pushed"))
        val view = checkNotNull(widgets.getViewFor(id))
        assertEquals("Pushed", view.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_progress).visibility)
    }
}
