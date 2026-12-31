package com.fahadali.onemusic.ui.shelf

import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget

/** How a card is drawn. */
enum class CardKind {
    /** A square cover: albums, playlists, mixes. */
    SQUARE,

    /** A round picture: artists. */
    CIRCLE,

    /** A 16:9 still: music videos. */
    WIDE,

    /** A track row (48dp cover, title, artist, More options), four to a column: quick picks. */
    ROW,
}

/** What tapping a card does. */
sealed interface CardTarget {
    /** Plays this one song. */
    data class Play(val song: Song) : CardTarget

    /** Opens an album, playlist or artist page from YouTube Music. */
    data class Page(val target: OnlineTarget) : CardTarget

    /** Opens an album or artist page of the phone's own music. */
    data class Local(val group: LibraryGroup) : CardTarget

    /** A pinned page of the phone's own music (an album, artist, folder or playlist), by its key. */
    data class Kept(val key: String, val folder: Boolean = false) : CardTarget

    /** A mood or genre: its page of shelves. */
    data class Mood(val browseId: String, val params: String?, val title: String) : CardTarget

    /** Nothing (a card YouTube sent without anything to open). */
    data object None : CardTarget
}

/**
 * One card of a shelf, with its texts already written (built off the main thread; binding only sets them). [key] is unique in its
 * shelf ([com.fahadali.onemusic.engine.youtube.home.shelfCardKeys]) and gives the card's stable [id]. [art] is the picture's address
 * already asked at the card's size. [unavailable]: offline and not in the song cache, so the card is dimmed with a badge and a tap
 * says why. [playable]: a song the card plays at once.
 */
data class ShelfCard(
    val key: String,
    val kind: CardKind,
    val title: String,
    val subtitle: String,
    val art: String?,
    val target: CardTarget,
    val playable: Boolean = target is CardTarget.Play,
    val unavailable: Boolean = false,
    /** TalkBack's name for the card's More options button ("More options for …"), written with the card. */
    val moreDescription: String = title,
) {
    val id: Long = ShelfIds.of(key)

    /** [subtitle] as it is drawn: YouTube puts a heavy dot between its parts, the rest of the app One UI's light one. */
    val line: String = subtitle.replace(" • ", " · ")

    /** What TalkBack reads for the card: its title, then its line. */
    val description: String = if (subtitle.isEmpty()) title else "$title, $subtitle"

    /** The song the card plays, if it plays one. */
    val song: Song? get() = (target as? CardTarget.Play)?.song
}

/** Stable list ids from keys: a 64-bit FNV-1a hash, positive, so it never meets a list's own negative ids. */
object ShelfIds {
    fun of(key: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (c in key) {
            h = h xor c.code.toLong()
            h *= 0x100000001b3L
        }
        return h and Long.MAX_VALUE
    }
}
