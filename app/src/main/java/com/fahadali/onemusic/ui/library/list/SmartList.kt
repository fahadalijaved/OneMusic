package com.fahadali.onemusic.ui.library.list

import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.library.resolveListened
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry

/**
 * The Playlists tab's smart playlists: lists OneMusic keeps by itself from the library and the listening history. [key] opens the
 * page of one (a detail page, as a playlist's).
 */
enum class SmartList(val key: String) {
    /** Songs added to the phone in the last [RECENT_DAYS] days, newest first. */
    RECENTLY_ADDED("smart:recently_added"),

    /** The songs played most often (local listening history), most first. */
    MOST_PLAYED("smart:most_played"),

    /** The songs played last, latest first. */
    RECENTLY_PLAYED("smart:recently_played"),

    /** The YouTube Music songs downloaded to the phone, newest download first (listed once anything is downloaded). */
    DOWNLOADED("smart:downloaded");

    companion object {
        const val RECENT_DAYS = 30
        const val MAX_SONGS = 100

        fun byKey(key: String?): SmartList? = entries.firstOrNull { it.key == key }

        /** The downloaded songs of [snapshot], newest download first; a download whose file went missing is left out. */
        fun downloaded(snapshot: DownloadSnapshot): List<Song> =
            snapshot.songs.values.asSequence()
                .filter { !it.missing }
                .sortedWith(compareByDescending<com.fahadali.onemusic.engine.download.DownloadedSong> { it.addedAt }.thenBy { it.song.title })
                .map { it.song.toSong() }
                .toList()

        /** Songs on the phone added in the [RECENT_DAYS] days before [nowSeconds], newest first. */
        fun recentlyAdded(library: LibraryState.Ready, nowSeconds: Long): List<Song> {
            val from = nowSeconds - RECENT_DAYS * 86_400L
            return library.songs.filter { (it.localDateAddedSeconds ?: 0L) >= from }
                .sortedByDescending { it.localDateAddedSeconds ?: 0L }
                .take(MAX_SONGS)
        }

        /** When each song of [months] was last played (its id, epoch milliseconds). */
        fun lastPlayed(months: List<StoredBucket>): Map<String, Long> {
            val last = HashMap<String, Long>()
            for (month in months) for (track in month.tracks) last[track.id] = maxOf(last[track.id] ?: 0L, track.last)
            return last
        }

        /**
         * Whom, or which album, the plays in [months] went to most ([named] says whose a track's plays are; null, nobody's), as the song of
         * theirs played most. Only one whose page can be opened from that song ([leads]); null when there is none.
         */
        fun mostOf(months: List<StoredBucket>, library: LibraryState.Ready, named: (TrackEntry) -> String?, leads: (Song) -> Boolean): Song? {
            val tracks = LinkedHashMap<String, TrackEntry>()
            val plays = HashMap<String, Int>()
            for (month in months) for (track in month.tracks) {
                tracks.putIfAbsent(track.id, track)
                plays[track.id] = (plays[track.id] ?: 0) + track.plays
            }
            val byName = tracks.values.filter { (plays[it.id] ?: 0) > 0 }.groupBy { named(it)?.lowercase() }.filterKeys { !it.isNullOrBlank() }
            return byName.entries.sortedWith(
                compareByDescending<Map.Entry<String?, List<TrackEntry>>> { (_, own) -> own.sumOf { plays[it.id] ?: 0 } }.thenBy { it.key },
            ).firstNotNullOfOrNull { (_, own) ->
                own.sortedByDescending { plays[it.id] ?: 0 }
                    .firstNotNullOfOrNull { library.resolveListened(it.id, it.title, it.artist, it.album, it.art)?.takeIf(leads) }
            }
        }

        /**
         * The songs in [months] of listening (newest month first), on the phone or streamed: by plays ([MOST_PLAYED]) or by the last time
         * they played ([RECENTLY_PLAYED]). Files no longer on the phone are left out; an entry whose id now names another song is looked for by
         * its title and artist.
         */
        fun fromListening(list: SmartList, months: List<StoredBucket>, library: LibraryState.Ready, most: Int = MAX_SONGS): List<Song> {
            val plays = HashMap<String, Int>()
            val last = HashMap<String, Long>()
            val named = HashMap<String, TrackEntry>()
            for (month in months) for (track in month.tracks) {
                named.putIfAbsent(track.id, track)
                plays[track.id] = (plays[track.id] ?: 0) + track.plays
                last[track.id] = maxOf(last[track.id] ?: 0L, track.last)
            }
            val ids = when (list) {
                DOWNLOADED -> emptyList()
                MOST_PLAYED -> plays.entries.filter { it.value > 0 }.sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { last[it.key] ?: 0L },
                ).map { it.key }
                RECENTLY_PLAYED -> last.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key }
                RECENTLY_ADDED -> emptyList()
            }
            // An id is a content URI; MediaStore may have given it to another file since, so the played title must agree.
            return ids.asSequence()
                .mapNotNull { id -> named[id]?.let { library.resolveListened(id, it.title, it.artist, it.album, it.art) } }
                .distinctBy { it.videoId }
                .take(most)
                .toList()
        }
    }
}
