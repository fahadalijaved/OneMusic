package com.fahadali.onemusic.engine.playback.stream

import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import java.io.IOException

/**
 * A track that cannot be played, for a reason that will read the same in ten seconds: an age gate no session gets past, a takedown,
 * a region block, a live broadcast. Its own type so recovery can tell it from a failure worth retrying: a load error carries only
 * the exception it was given, so the difference has to travel in the type. [reason] is a sentence worth showing.
 */
class UnplayableException(val reason: String) : IOException(reason)

/**
 * A track playback had to pass over because it cannot be played, as the app tells the listener ([PlaybackRuntime.UNPLAYABLE_NOTICE]).
 * [serial] tells two notices for the same track apart.
 */
data class UnplayableNotice(val title: String?, val kind: Kind, val serial: Long) {
    enum class Kind {
        /** A live broadcast (this build plays none). */
        LIVE,

        /** Age-restricted, and no account is signed in: signing in may unlock it. */
        SIGN_IN,

        /** Every way of finding its stream came up empty just now ([StreamResolver.NO_STREAM]): a later try may work. */
        NO_STREAM,

        /** YouTube doesn't trust the connection and no account is signed in ([StreamResolver.NOT_TRUSTED]): signing in helps, or no VPN. */
        NOT_TRUSTED,

        /** Anything else: a takedown, a region block, paid or private content. */
        OTHER,
    }

    companion object {
        /** The kind of [reason] (an [UnplayableException.reason]). */
        fun kindOf(reason: String): Kind = when (reason) {
            StreamResolver.LIVE -> Kind.LIVE
            StreamResolver.AGE_RESTRICTED_SIGNED_OUT -> Kind.SIGN_IN
            StreamResolver.NO_STREAM -> Kind.NO_STREAM
            StreamResolver.NOT_TRUSTED -> Kind.NOT_TRUSTED
            else -> Kind.OTHER
        }
    }
}
