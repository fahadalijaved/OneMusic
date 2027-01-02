package com.fahadali.onemusic.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The widgets' buttons. Playback is reached by binding the media session with a controller, as the app's screens do, never by
 * starting the service: starting a service from the background is refused, binding is not. Binding creates the service when the
 * app's process is gone; it restores the saved queue as it starts, and a play with nothing in the player resumes the last queue
 * through the session's own playback resumption (the notification's and headsets' path), so play works from a cold start.
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action?.takeIf { it in ACTIONS } ?: return
        // Kept open while the controller connects: it may arrive after this method has returned.
        val pending = goAsync()
        val handler = Handler(Looper.getMainLooper())
        val done = AtomicBoolean(false)
        fun finish() {
            if (done.compareAndSet(false, true)) runCatching { pending.finish() }
        }
        val future = connection(context.applicationContext)
        future.addListener(
            {
                val controller = runCatching { future.get() }.getOrNull()
                if (controller != null) runCatching { perform(controller, action) }
                // Android hands this app its next tap only when this one is finished, so it is let go at once; only a play that has to
                // start the service is held until it sounds, for the service keeps itself up from then on.
                if (controller == null || !controller.playWhenReady || controller.isPlaying) finish()
                else {
                    val sounding = object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (!isPlaying) return
                            controller.removeListener(this)
                            finish()
                        }
                    }
                    controller.addListener(sounding)
                    handler.postDelayed({ controller.removeListener(sounding); finish() }, SETTLE_MS)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        // A session that never connects must not leave the broadcast open until the system calls it unresponsive.
        handler.postDelayed(::finish, GIVE_UP_MS)
    }

    companion object {
        /** The connection to the player, which the taps that come soon after share. Main thread. */
        private var held: ListenableFuture<MediaController>? = null
        private val hands = Handler(Looper.getMainLooper())
        private val letGo = Runnable { held?.let(MediaController::releaseFuture); held = null }

        private fun connection(app: Context): ListenableFuture<MediaController> {
            val known = held?.takeIf { !it.isDone || runCatching { it.get().isConnected }.getOrDefault(false) }
            if (known == null) letGo.run()
            hands.removeCallbacks(letGo)
            hands.postDelayed(letGo, HELD_MS)
            return known ?: MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync().also { held = it }
        }

        private const val PREFIX = "com.fahadali.onemusic.widget.action."
        const val ACTION_PLAY_PAUSE = PREFIX + "PLAY_PAUSE"
        const val ACTION_PREVIOUS = PREFIX + "PREVIOUS"
        const val ACTION_NEXT = PREFIX + "NEXT"
        const val ACTION_LIKE = PREFIX + "LIKE"
        const val ACTION_SHUFFLE = PREFIX + "SHUFFLE"
        const val ACTION_REPEAT = PREFIX + "REPEAT"

        /** A row of the large widget's Up next: that song plays now. */
        val ACTIONS_UP_NEXT = List(NowPlaying.UP_NEXT) { PREFIX + "UP_NEXT_" + (it + 1) }

        private val ACTIONS = listOf(ACTION_PLAY_PAUSE, ACTION_PREVIOUS, ACTION_NEXT, ACTION_LIKE) + ACTIONS_UP_NEXT + listOf(ACTION_SHUFFLE, ACTION_REPEAT)

        /** How long a play that is still finding its stream holds the broadcast. */
        private const val SETTLE_MS = 2_000L

        /** How long the connection is kept after a tap: past the longest wait for a session. */
        private const val HELD_MS = 10_000L

        /** Backstop for a session that never connects, well inside a broadcast's time. */
        private const val GIVE_UP_MS = 8_000L

        private const val REQUEST_BASE = 200

        /** The button's intent: one per action (only the action and the request code tell them apart). */
        fun pendingIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_BASE + ACTIONS.indexOf(action),
            // To the front: a tap would wait behind the phone's other errands.
            Intent(context, WidgetActionReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /**
         * [action] on [player]. Play with an empty player asks the session to resume (the last queue, or the songs on the phone); at
         * the end of the queue it starts the last song again. Skipping while paused stays paused, as everywhere else.
         */
        fun perform(player: Player, action: String) {
            when (action) {
                ACTION_PLAY_PAUSE -> if (player.mediaItemCount > 0 && !Util.shouldShowPlayButton(player, false)) {
                    player.pause()
                } else {
                    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                    if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
                    player.play()
                }
                ACTION_NEXT -> if (player.mediaItemCount > 0) {
                    player.seekToNext()
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                }
                ACTION_PREVIOUS -> if (player.mediaItemCount > 0) {
                    player.seekToPrevious()
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                }
                in ACTIONS_UP_NEXT -> {
                    val row = player.nextMediaItemIndex + ACTIONS_UP_NEXT.indexOf(action)
                    if (player.nextMediaItemIndex >= 0 && row < player.mediaItemCount) {
                        player.seekToDefaultPosition(row)
                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                        player.play()
                    }
                }
                ACTION_LIKE -> send(player, SessionCommands.TOGGLE_FAVORITE)
                ACTION_SHUFFLE -> send(player, SessionCommands.TOGGLE_SHUFFLE)
                ACTION_REPEAT -> send(player, SessionCommands.CYCLE_REPEAT)
            }
        }

        private fun send(player: Player, command: String) {
            (player as? MediaController)?.sendCustomCommand(SessionCommands.command(command), Bundle.EMPTY)
        }
    }
}
