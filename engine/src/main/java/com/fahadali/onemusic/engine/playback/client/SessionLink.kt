package com.fahadali.onemusic.engine.playback.client

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * A connection to the playback service's session: its player (a MediaController in the app) and its custom commands. An
 * interface so the client's bookkeeping can be tested without a service.
 */
interface SessionLink {
    val player: Player

    /** The session's extras as last received (the queue-refresh handshake reads them). */
    val sessionExtras: Bundle

    /** Sends custom command [action] with [args]. */
    fun send(action: String, args: Bundle = Bundle.EMPTY): ListenableFuture<SessionResult>

    fun release()

    /** What the session tells a connected link besides the player's own events. */
    fun interface Listener {
        fun onExtrasChanged(extras: Bundle)

        /** A custom command the session sent this link ([SessionCommands.STREAM_STATUS]). */
        fun onCommand(action: String, args: Bundle) = Unit
    }
}

/** Opens a [SessionLink]; the result is delivered on the main thread. */
fun interface SessionConnector {
    fun connect(listener: SessionLink.Listener): ListenableFuture<SessionLink>

    companion object {
        /** A MediaController on [PlaybackService]'s session. */
        fun forService(context: Context): SessionConnector = SessionConnector { listener ->
            val app = context.applicationContext
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val future = MediaController.Builder(app, token)
                .setListener(object : MediaController.Listener {
                    override fun onExtrasChanged(controller: MediaController, extras: Bundle) = listener.onExtrasChanged(extras)

                    override fun onCustomCommand(
                        controller: MediaController,
                        command: SessionCommand,
                        args: Bundle,
                    ): ListenableFuture<SessionResult> {
                        listener.onCommand(command.customAction, args)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                })
                .setApplicationLooper(app.mainLooper)
                .buildAsync()
            Futures.transform(future, { ControllerLink(it) }, ContextCompat.getMainExecutor(app))
        }
    }
}

/** [SessionLink] over a connected MediaController. */
private class ControllerLink(private val controller: MediaController) : SessionLink {
    override val player: Player get() = controller
    override val sessionExtras: Bundle get() = controller.sessionExtras

    override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
        controller.sendCustomCommand(SessionCommands.command(action), args)

    override fun release() = controller.release()
}
