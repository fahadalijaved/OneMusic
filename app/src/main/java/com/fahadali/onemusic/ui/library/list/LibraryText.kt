package com.fahadali.onemusic.ui.library.list

import android.content.res.Resources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.ArtistSort
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.FolderSort
import com.fahadali.onemusic.engine.library.GenreSort
import com.fahadali.onemusic.engine.library.OwnOrder
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.library.SortKey
import com.fahadali.onemusic.engine.library.TrackSort
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The words library lists are written with. The app's are [ResourceText]; tests write their own. Safe to use off the main thread. */
interface LibraryText {
    /** Two facts on one line: "Lena Marsh · 3:45". */
    fun join(first: String, second: String): String

    fun songs(count: Int): String

    fun albums(count: Int): String

    /** How many folders are in one, in a tree of folders. */
    fun folders(count: Int): String

    /** A Date added heading: "December 2026". */
    fun month(month: YearMonth): String

    /** Recently played's heading for [day], as seen on [today]: "Today", "Yesterday", "Monday", then "12 December". */
    fun day(day: LocalDate, today: LocalDate): String = day.toString()

    /** The heading of songs MediaStore gave no date for. */
    val noDate: String

    /** The heading of songs with no album tag (Album sort). */
    val noAlbum: String

    /** A page's songs were filtered and none is left. */
    val nothingMatches: String get() = "No songs match"

    /** Where the way to a folder begins: the Folders tab. */
    val allFolders: String

    /** A folder page's headings: the folders inside it, then its own songs. */
    val foldersHeading: String
    val songsHeading: String

    /** A sort's name, as its menu item and the header say it. */
    fun sortName(sort: SortKey): String

    /** A length in words: "43 min", "2 h 10 min". */
    fun length(ms: Long): String

    /** "Album", "Artist", "Playlist": what a thing is. */
    val albumWord: String
    val artistWord: String get() = "Artist"
    val playlistWord: String

    /** An album page's disc heading: "Disc 2". */
    fun disc(number: Int): String

    /** An album page's shelf of the artist's other albums: "More by Lena Marsh". */
    fun moreBy(artist: String): String

    /** The Playlists tab under its cards while there is no playlist of the user's. */
    val noPlaylists: String

    /** A smart playlist's name. */
    fun smartTitle(list: SmartList): String

    /** A song kept by a playlist or the favourites that is no longer on this phone: its row's line. */
    val notOnPhone: String

    /** A kept song's artist when none was kept. */
    val unknownArtist: String

    /** The Favourites tab's heading over the songs liked on the YouTube Music account (by date added). */
    val likedHeading: String

    /** A YouTube Music playlist's line on the Playlists tab: "YouTube Music · 34 songs" ([count] null: not known). */
    fun youTubePlaylist(count: Int?): String

    /** Where an album or artist of the account's comes from, in its line: "YouTube Music". */
    val youTubeMusic: String get() = "YouTube Music"

    /** A YouTube Music song's line offline when it does not play offline. */
    val notAvailableOffline: String get() = "Not available offline"

    /** Favourites offline with none of its YouTube Music songs on the phone. */
    val onlineNeedConnection: String get() = "Online favourites need a connection"
}

/** [LibraryText] from the app's strings. */
class ResourceText(private val res: Resources, private val locale: Locale = Locale.getDefault()) : LibraryText {

    private val monthFormat = DateTimeFormatter.ofPattern(
        android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMyyyy"),
        locale,
    )

    private fun format(skeleton: String) = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    private val weekdayFormat by lazy { format("EEEE") }
    private val dayFormat by lazy { format("dMMMM") }
    private val dayYearFormat by lazy { format("dMMMMyyyy") }

    override fun join(first: String, second: String): String = res.getString(R.string.track_row_subtitle, first, second)

    override fun songs(count: Int): String = res.getQuantityString(R.plurals.tracks_count, count, count)

    override fun albums(count: Int): String = res.getQuantityString(R.plurals.albums_count, count, count)

    override fun folders(count: Int): String = res.getQuantityString(R.plurals.folders_count, count, count)

    override fun month(month: YearMonth): String = monthFormat.format(month)

    override fun day(day: LocalDate, today: LocalDate): String = when (val ago = ChronoUnit.DAYS.between(day, today)) {
        0L -> res.getString(R.string.day_today)
        1L -> res.getString(R.string.day_yesterday)
        else -> (if (ago in 2L..6L) weekdayFormat else if (day.year == today.year) dayFormat else dayYearFormat).format(day)
    }

    override val noDate: String = res.getString(R.string.library_no_date)
    override val noAlbum: String = res.getString(R.string.library_no_album)
    override val nothingMatches: String get() = res.getString(R.string.page_filter_nothing)
    override val allFolders: String = res.getString(R.string.tab_folders)
    override val foldersHeading: String = res.getString(R.string.library_folders_heading)
    override val songsHeading: String = res.getString(R.string.library_songs_heading)

    override fun sortName(sort: SortKey): String = res.getString(sortNameRes(sort))

    override fun length(ms: Long): String {
        val minutes = ((ms + 30_000) / 60_000).toInt()
        return if (minutes < 60) res.getString(R.string.length_minutes, minutes)
        else res.getString(R.string.length_hours, minutes / 60, minutes % 60)
    }

    override val albumWord: String = res.getString(R.string.page_album)
    override val artistWord: String = res.getString(R.string.page_artist)
    override val playlistWord: String = res.getString(R.string.page_playlist)
    override fun disc(number: Int): String = res.getString(R.string.page_disc, number)
    override fun moreBy(artist: String): String = res.getString(R.string.page_more_by, artist)
    override val noPlaylists: String = res.getString(R.string.empty_playlists_text)
    override fun smartTitle(list: SmartList): String = res.getString(smartTitleRes(list))
    override val notOnPhone: String = res.getString(R.string.song_not_on_phone)
    override val unknownArtist: String = res.getString(R.string.unknown_artist)
    override val likedHeading: String = res.getString(R.string.favourites_liked_heading)
    override val notAvailableOffline: String = res.getString(R.string.ytm_not_available_offline)
    override val onlineNeedConnection: String = res.getString(R.string.favourites_online_need_connection)
    override val youTubeMusic: String = res.getString(R.string.youtube_music_source)

    override fun youTubePlaylist(count: Int?): String = if (count == null) youTubeMusic else join(youTubeMusic, songs(count))

    companion object {
        fun smartTitleRes(list: SmartList): Int = when (list) {
            SmartList.RECENTLY_ADDED -> R.string.smart_recently_added
            SmartList.MOST_PLAYED -> R.string.smart_most_played
            SmartList.RECENTLY_PLAYED -> R.string.smart_recently_played
            SmartList.DOWNLOADED -> R.string.smart_downloaded
        }

        fun sortNameRes(sort: SortKey): Int = when (sort) {
            OwnOrder -> R.string.sort_own
            TrackSort.NAME, AlbumSort.NAME, ArtistSort.NAME, FolderSort.NAME, GenreSort.NAME, FavouriteSort.NAME, PlaylistSort.NAME -> R.string.sort_name
            TrackSort.ARTIST, AlbumSort.ARTIST, FavouriteSort.ARTIST -> R.string.sort_artist
            FavouriteSort.DATE_ADDED -> R.string.sort_date_added
            PlaylistSort.MODIFIED -> R.string.sort_date_modified
            PlaylistSort.CUSTOM -> R.string.sort_custom
            TrackSort.ALBUM -> R.string.sort_album
            TrackSort.DATE_ADDED, AlbumSort.DATE_ADDED -> R.string.sort_date_added
            TrackSort.DURATION -> R.string.sort_duration
            AlbumSort.YEAR -> R.string.sort_year
            ArtistSort.ALBUMS -> R.string.sort_album_count
            ArtistSort.SONGS, FolderSort.SONGS, GenreSort.SONGS -> R.string.sort_song_count
            FolderSort.PATH -> R.string.sort_path
            else -> R.string.sort_name
        }
    }
}
