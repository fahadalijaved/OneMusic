package com.fahadali.onemusic.engine.scrobble

import com.fahadali.onemusic.engine.library.ArtistCredit
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.isOnline
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One song heard, as a listening site keeps it. [startedAt]: when it began, in seconds since 1970. */
@Serializable
data class Scrobble(
    @SerialName("a") val artist: String,
    @SerialName("t") val title: String,
    @SerialName("l") val album: String? = null,
    /** 0: not known. */
    @SerialName("d") val seconds: Int = 0,
    @SerialName("s") val startedAt: Long = 0,
    /** Its address on YouTube Music, for whoever looks at the listener's page (or a bot that reads it) to open; null for a file. */
    @SerialName("u") val link: String? = null,
) {
    companion object {
        /** [song] as the sites know it: under its first artist only when [mainArtist] is asked for. Null for one with no name to go by: a file
         * without an artist (a voice note, a recording) says one of [unknown] for it. */
        fun of(song: Song, durationMs: Long, startedAt: Long, mainArtist: Boolean, unknown: Set<String> = emptySet()): Scrobble? {
            val artist = (if (mainArtist) ArtistCredit.primary(song.artist) else null) ?: song.artist
            if (artist.isBlank() || song.title.isBlank() || unknown.any { it.equals(artist.trim(), ignoreCase = true) }) return null
            val length = durationMs.takeIf { it > 0 } ?: song.durationMillis()
            return Scrobble(artist.trim(), song.title.trim(), song.albumName?.trim()?.takeIf { it.isNotEmpty() }, (length / 1000).toInt(), startedAt,
                link = if (song.isOnline()) "https://music.youtube.com/watch?v=${song.videoId}" else null)
        }
    }
}

/** What a site said to a scrobble. */
enum class ScrobbleAnswer {
    /** Kept. */
    KEPT,

    /** Not now (no connection, or the site is down or busy): asked again later. */
    LATER,

    /** The listener's login no longer holds: nothing more is sent until they sign in again. */
    SIGNED_OUT,

    /** Never: the site does not take this one. */
    REFUSED,

    /** The login is good, but the site takes no songs until the listener has verified their email address there: they wait. */
    EMAIL,

    /** The login is good, but the site has put the listener's account on hold: they wait. */
    ON_HOLD,
}

/** A listening site the listener is signed in to. */
interface ScrobbleSite {
    /** Shows [song] as playing now. Best effort; the answer says how the account stands. */
    suspend fun nowPlaying(song: Scrobble): ScrobbleAnswer

    /** Adds [songs] (at most [batch]) to the listener's history. */
    suspend fun submit(songs: List<Scrobble>): ScrobbleAnswer

    val batch: Int
}

/** The sites OneMusic knows. */
enum class ScrobbleSiteId(val word: String) { LASTFM("lastfm"), LISTENBRAINZ("listenbrainz") }

/** The listener's logins; kept encrypted, and left out of backups. */
@Serializable
data class ScrobbleLogins(
    @SerialName("lastfm") val lastFm: Login? = null,
    @SerialName("listenbrainz") val listenBrainz: Login? = null,
) {
    /** [name]: whose it is, shown in Settings. [key]: Last.fm's session, or the listener's ListenBrainz token. */
    @Serializable
    data class Login(@SerialName("n") val name: String, @SerialName("k") val key: String) {
        // Never the key: a log or a crash report may hold this.
        override fun toString() = "Login($name)"
    }

    fun of(site: ScrobbleSiteId): Login? = when (site) {
        ScrobbleSiteId.LASTFM -> lastFm
        ScrobbleSiteId.LISTENBRAINZ -> listenBrainz
    }

    fun with(site: ScrobbleSiteId, login: Login?): ScrobbleLogins = when (site) {
        ScrobbleSiteId.LASTFM -> copy(lastFm = login)
        ScrobbleSiteId.LISTENBRAINZ -> copy(listenBrainz = login)
    }
}
