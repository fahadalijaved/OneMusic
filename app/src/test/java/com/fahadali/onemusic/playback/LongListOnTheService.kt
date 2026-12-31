package com.fahadali.onemusic.playback

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.graph
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** A long list (60 songs of the phone) playing on the playback service itself, which holds only the next stretch of it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
abstract class LongListOnTheService {

    protected val app = ApplicationProvider.getApplicationContext<OneMusicApp>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var service: ServiceController<PlaybackService>
    protected lateinit var session: MediaSession
    private lateinit var controller: MediaController
    protected lateinit var actions: PlaybackActions

    private inner class Link : SessionLink {
        override val player: Player get() = controller
        override val sessionExtras: Bundle get() = controller.sessionExtras
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
            controller.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)

        override fun release() = Unit
    }

    protected fun until(what: String, condition: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what" }
            main.idleFor(Duration.ofMillis(5))
            Thread.sleep(2)
        }
    }

    protected fun <T> run(block: suspend () -> T): T {
        val work = scope.async { block() }
        until("the command answered") { work.isCompleted }
        return work.getCompleted()
    }

    protected val held: Int get() = session.player.mediaItemCount
    protected val upcoming: Int get() = held - 1 - session.player.currentMediaItemIndex
    protected val undo get() = app.graph.runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE]

    protected val songs = List(60) { i ->
        Song(videoId = "content://media/external/audio/media/$i", title = "Song $i", artist = "Artist", thumbnailUrl = null, localUri = "content://media/external/audio/media/$i")
    }

    @Before
    fun setUp() {
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            app.packageName, 0, 0, MediaLibraryInfo.VERSION_INT, MediaLibraryInfo.VERSION_INT, true, Bundle.EMPTY, true,
        )
        session = checkNotNull(service.get().onGetSession(info))
        val connecting = MediaController.Builder(app, session.token).buildAsync()
        until("connected") { connecting.isDone }
        controller = connecting.get()
        actions = PlaybackActions(PlaybackClient(connector = { Futures.immediateFuture<SessionLink>(Link()) }, scope = scope), app.graph.settings)
        assertTrue(run { actions.playContext(songs, 0, QueueSource("Tracks", PlaybackSourceType.LIBRARY), shuffle = false) })
        until("the next stretch is there") { upcoming >= 25 }
    }

    @After
    fun tearDown() {
        controller.release()
        scope.cancel()
        service.destroy()
    }
}
