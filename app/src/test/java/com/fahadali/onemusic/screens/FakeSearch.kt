package com.fahadali.onemusic.screens

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.BrowseItem
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import com.fahadali.onemusic.ui.search.OnlineSongSearch

/**
 * YouTube Music's search for screen tests: made-up songs, videos, albums, artists and playlists for any words (no real ids or
 * people), suggestions and typeahead, each answering at once. Pictures are web addresses the fake image loader paints.
 */
object FakeSearch : OnlineSongSearch {

    private fun art(kind: String, n: Int) = "https://lh3.googleusercontent.com/fake-$kind-$n=w120-h120"

    private val songTitles = listOf(
        "Marigold" to "Ada Mire", "Marigold (Acoustic)" to "Ada Mire", "Marigold Skies" to "Harbour Lights",
        "Fields of Marigold" to "Marlow Fen", "Marigold Lane" to "The Quiet Hours", "Marigolds" to "Kestrel Lane",
    )

    fun song(n: Int, video: Boolean = false): Song {
        val (title, artist) = songTitles[n % songTitles.size]
        return Song(
            "${if (video) "vsv" else "vss"}%08d".format(n), if (video) "$title (Official Video)" else title, artist,
            art(if (video) "video" else "song", n), durationText = "3:%02d".format((10 + n * 7) % 60), isVideo = video,
        )
    }

    private fun album(n: Int) = BrowseItem("MPREb_srch%05d".format(n), listOf("Marigold", "Golden Hour", "Field Notes", "Small Hours")[n % 4],
        "Album • ${listOf("Ada Mire", "Marlow Fen", "Juniper Vale", "Ottoline")[n % 4]} • 202${n % 5}", art("album", n), BrowseType.ALBUM)

    private fun artist(n: Int) = BrowseItem("UCsrch%018d".format(n), listOf("Marigold Band", "Ada Mire", "Mari Gold", "The Marigolds")[n % 4],
        "Artist • ${n + 1}.${n}M monthly audience", art("artist", n), BrowseType.ARTIST)

    private fun playlist(n: Int) = BrowseItem("VLPLsrch%06d".format(n), listOf("Marigold Mix", "Golden Summer", "Flower Songs", "Calm Mornings")[n % 4],
        "Playlist • OneMusic • ${20 + n} songs", art("list", n), BrowseType.PLAYLIST)

    override suspend fun songs(query: String): Result<List<Song>> = Result.success(List(6) { song(it) })

    override suspend fun page(query: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> {
        val rows: List<SearchResult> = when (filter) {
            OnlineSearchFilter.ALL -> listOf(SearchResult.TopTrack(song(0))) + List(4) { SearchResult.Track(song(it + 1)) } +
                List(4) { SearchResult.Browse(album(it)) } + List(4) { SearchResult.Browse(artist(it)) } + List(4) { SearchResult.Browse(playlist(it)) }
            OnlineSearchFilter.SONGS -> List(12) { SearchResult.Track(song(it)) }
            OnlineSearchFilter.VIDEOS -> List(10) { SearchResult.Track(song(it, video = true)) }
            OnlineSearchFilter.ALBUMS -> List(8) { SearchResult.Browse(album(it)) }
            OnlineSearchFilter.ARTISTS -> List(8) { SearchResult.Browse(artist(it)) }
            OnlineSearchFilter.PLAYLISTS -> List(8) { SearchResult.Browse(playlist(it)) }
            OnlineSearchFilter.LIBRARY -> listOf(SearchResult.Track(song(0)), SearchResult.Browse(album(0)), SearchResult.Browse(playlist(1)), SearchResult.Track(song(3)))
            else -> emptyList()
        }
        return Result.success(OnlineMusic.SearchPage(rows, if (filter == OnlineSearchFilter.ALL || filter == OnlineSearchFilter.LIBRARY) null else "more"))
    }

    override suspend fun more(token: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> = kotlinx.coroutines.awaitCancellation()

    override suspend fun suggestions(input: String): Result<List<String>> =
        Result.success(listOf("$input lyrics", "$input acoustic", "$input ada mire", "$input remix"))

    override suspend fun typeahead(input: String): Result<List<SearchResult>> =
        Result.success(listOf(SearchResult.Browse(artist(1)), SearchResult.Browse(album(0)), SearchResult.Track(song(2))))
}
