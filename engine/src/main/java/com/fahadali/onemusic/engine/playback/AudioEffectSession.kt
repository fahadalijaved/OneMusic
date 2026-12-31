package com.fahadali.onemusic.engine.playback

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * Tells the phone's sound effects (One UI's SoundAssistant and Dolby Atmos, equalizer apps) which audio session plays music, by the
 * standard open and close broadcasts. The session is advertised while playback is meant to run (playing, or buffering to play), so
 * an effect can attach before the first sound comes out, and closed as soon as it is not.
 */
@OptIn(UnstableApi::class)
internal class AudioEffectSession(private val context: Context) {

    private var advertised = C.AUDIO_SESSION_ID_UNSET

    /** Opens, keeps or closes the advertised session to match [player] now. */
    fun update(player: ExoPlayer) {
        val sessionId = player.audioSessionId
        if (!shouldAdvertise(player.playWhenReady, player.playbackState, sessionId)) {
            close()
            return
        }
        if (advertised == sessionId) return
        close()
        advertised = sessionId
        context.sendBroadcast(
            Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC),
        )
    }

    /** Closes the advertised session, if one is open. */
    fun close() {
        val sessionId = advertised
        if (sessionId == C.AUDIO_SESSION_ID_UNSET) return
        advertised = C.AUDIO_SESSION_ID_UNSET
        context.sendBroadcast(
            Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName),
        )
    }

    companion object {
        /** Whether a session should be advertised: playback meant to run, the player buffering or ready, a real session id. */
        fun shouldAdvertise(playWhenReady: Boolean, playbackState: Int, sessionId: Int): Boolean =
            playWhenReady &&
                (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY) &&
                sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0
    }
}
