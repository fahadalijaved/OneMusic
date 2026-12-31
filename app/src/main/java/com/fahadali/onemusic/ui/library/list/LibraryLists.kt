package com.fahadali.onemusic.ui.library.list

import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.ArtistSort
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.FolderSort
import com.fahadali.onemusic.engine.library.GenreSort
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.library.discs
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.format.formatDuration
import com.fahadali.onemusic.engine.library.LetterIndex
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.model.ROW_ART_PX
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import com.fahadali.onemusic.engine.settings.FavouriteFilters

/**
 * Builds the library lists ([ListModel]): sorted, cut into sections, every line's text written, the index worked out. Pure and
 * meant for a background thread: a page never sorts, groups or formats anything on the main thread.
 *
 * Sections:
 * - Sorts by a name (Name, Artist, Album) run on without headings; the A-Z index lists the letters once
 *   the list has [INDEX_MIN_ROWS] rows or more.
 * - Date added groups by month, newest first unless reversed.
 * - Other sorts are one group.
 * - Grids have no headings: the index scrolls to the first tile of each letter.
 */
class LibraryLists(
    val text: LibraryText,
    private val letters: LetterIndex,
    private val sort: LibrarySort = LibrarySort(),
) {

    /** Names in the phone's alphabetical order, case and accents set aside. */
    private val names: Comparator<String> by lazy {
        val collator = java.text.Collator.getInstance().apply { strength = java.text.Collator.PRIMARY }
        Comparator { a, b -> collator.compare(a, b) }
    }

    /** One heading of a list: its label, and whether the A-Z index lists it (letters do; months and "No album" do not). */
    private data class Heading(val label: String, val indexed: Boolean)

    /** The Tracks tab: every song, [order]ed, [reversed] or not. */
    fun tracks(songs: List<Song>, order: TrackSort, reversed: Boolean, revision: Long): ListModel {
        val sorted = sort.tracks(songs, order, reversed)
        val heading: ((Song) -> Heading)? = when (order) {
            TrackSort.NAME -> { s -> letter(s.title) }
            TrackSort.ARTIST -> { s -> letter(s.artist) }
            TrackSort.ALBUM -> { s -> s.albumName?.let(::letter) ?: Heading(text.noAlbum, indexed = false) }
            TrackSort.DATE_ADDED -> { s -> month(s.localDateAddedSeconds) }
            TrackSort.DURATION -> null
        }
        val header = LibraryItem.Header(text.sortName(order), reversed, sorted.size)
        return build(revision, header, sorted, heading, grid = false, songs = sorted) { song, index ->
            LibraryItem.SongRow(song, song.artist, index, LibraryItem.songId(song))
        }
    }

    /** The Albums tab. [songsOf] gives a group's songs in its page's order (what Play and Shuffle take, album after album). */
    fun albums(
        albums: List<LibraryGroup>,
        order: AlbumSort,
        reversed: Boolean,
        grid: Boolean,
        songsOf: (LibraryGroup) -> List<Song>,
        revision: Long,
    ): ListModel {
        val sorted = sort.albums(albums, order, reversed)
        val heading: ((LibraryGroup) -> Heading)? = when (order) {
            AlbumSort.NAME -> { g -> letter(g.title) }
            AlbumSort.ARTIST -> { g -> letter(g.subtitle.orEmpty()) }
            AlbumSort.DATE_ADDED -> { g -> month(g.dateAddedSeconds) }
            AlbumSort.YEAR -> null
        }
        val songs = sorted.flatMap(songsOf)
        val header = LibraryItem.Header(text.sortName(order), reversed, songs.size)
        return build(revision, header, sorted, heading, grid, songs) { group, _ ->
            val artist = group.subtitle.orEmpty()
            val second = if (group.online != null) text.youTubeMusic else text.songs(group.songCount)
            if (grid) LibraryItem.Tile(group, artist, LibraryItem.groupId(group.key), count = second)
            else LibraryItem.GroupRow(group, if (artist.isBlank()) second else text.join(artist, second), LibraryItem.groupId(group.key))
        }
    }

    /** The Artists tab. */
    fun artists(
        artists: List<LibraryGroup>,
        order: ArtistSort,
        reversed: Boolean,
        grid: Boolean,
        songsOf: (LibraryGroup) -> List<Song>,
        revision: Long,
    ): ListModel {
        val sorted = sort.artists(artists, order, reversed)
        val heading: ((LibraryGroup) -> Heading)? = if (order == ArtistSort.NAME) { g -> letter(g.title) } else null
        val songs = sorted.flatMap(songsOf)
        val header = LibraryItem.Header(text.sortName(order), reversed, songs.size)
        return build(revision, header, sorted, heading, grid, songs) { group, _ ->
            val counts = if (group.online != null) text.youTubeMusic
            else if (group.albumCount > 0) text.join(text.albums(group.albumCount), text.songs(group.songCount)) else text.songs(group.songCount)
            if (grid) LibraryItem.Tile(group, if (group.online != null) counts else text.songs(group.songCount), LibraryItem.groupId(group.key))
            else LibraryItem.GroupRow(group, counts, LibraryItem.groupId(group.key))
        }
    }

    /** The Folders tab, each folder with its path. Name sort has the index (to each letter's first folder). */
    fun folders(
        folders: List<LibraryGroup>,
        order: FolderSort,
        reversed: Boolean,
        songsOf: (LibraryGroup) -> List<Song>,
        revision: Long,
        /** [folders] are the outermost ones of a tree: how many folders are right inside one, said in place of its path. Null: a list. */
        inside: ((LibraryGroup) -> Int)? = null,
    ): ListModel {
        val sorted = sort.folders(folders, order, reversed)
        val songs = sorted.flatMap(songsOf)
        val header = LibraryItem.Header(text.sortName(order), reversed, songs.size)
        return named(header, sorted, songs, byName = order == FolderSort.NAME, revision) { folderRow(it, inside) }
    }

    /** The Genres tab (and Composers), laid out as Folders. Play and Shuffle take each song once, though it be in two of them. */
    fun genres(
        genres: List<LibraryGroup>,
        order: GenreSort,
        reversed: Boolean,
        songsOf: (LibraryGroup) -> List<Song>,
        revision: Long,
    ): ListModel {
        val sorted = sort.genres(genres, order, reversed)
        val songs = sorted.flatMap(songsOf).distinctBy { it.videoId }
        val header = LibraryItem.Header(text.sortName(order), reversed, songs.size)
        return named(header, sorted, songs, byName = order == GenreSort.NAME, revision) { genre ->
            LibraryItem.GroupRow(genre, text.songs(genre.songCount), LibraryItem.groupId(genre.key))
        }
    }

    /** Rows that run on without headings; sorted [byName] they have the index (to each letter's first row). */
    private fun named(
        header: LibraryItem.Header,
        sorted: List<LibraryGroup>,
        songs: List<Song>,
        byName: Boolean,
        revision: Long,
        row: (LibraryGroup) -> LibraryItem,
    ): ListModel {
        val items = ArrayList<LibraryItem>(sorted.size + 3)
        items += header
        val labels = ArrayList<String>()
        val starts = ArrayList<Int>()
        for (group in sorted) {
            if (byName) {
                val label = letters.label(group.title)
                if (labels.lastOrNull() != label) {
                    labels += label
                    starts += items.size
                }
            }
            items += row(group)
        }
        items += LibraryItem.End
        val indexed = byName && sorted.size >= INDEX_MIN_ROWS
        return ListModel(
            revision, items, songs,
            indexLabels = if (indexed) labels else emptyList(),
            indexStarts = if (indexed) starts.toIntArray() else IntArray(0),
        )
    }

    /**
     * A detail page's list: Shuffle and Play over [songs] (no sort), the folders inside it first when it is a folder ([folders], under
     * "Folders", then its songs under "Songs"). In a tree of folders the [way] to it stands over all that, the folders say what they hold
     * ([inside]) and run on into the songs without headings, and it plays all that is in the ones inside it as well ([below]), as its row
     * in the tree says.
     */
    fun page(
        songs: List<Song>,
        folders: List<LibraryGroup> = emptyList(),
        revision: Long,
        below: List<Song> = emptyList(),
        inside: ((LibraryGroup) -> Int)? = null,
        way: LibraryItem.PathBar? = null,
    ): ListModel {
        val items = ArrayList<LibraryItem>(songs.size + folders.size + 5)
        if (way != null) items += way
        items += LibraryItem.Header(sortLabel = null, reversed = false, songCount = (songs + below).distinctBy { it.videoId }.size)
        val headed = folders.isNotEmpty() && way == null
        if (headed) items += LibraryItem.Section(text.foldersHeading, LibraryItem.sectionId(text.foldersHeading, 0))
        folders.forEach { items += folderRow(it, inside) }
        if (headed && songs.isNotEmpty()) items += LibraryItem.Section(text.songsHeading, LibraryItem.sectionId(text.songsHeading, 1))
        songs.forEachIndexed { i, song -> items += LibraryItem.SongRow(song, song.artist, i, LibraryItem.songId(song)) }
        items += LibraryItem.End
        return ListModel(revision, items, (songs + below).distinctBy { it.videoId })
    }

    /** The way to [folder] in a [tree]: all folders, those of the tree it lies in from the outermost on, itself. */
    fun wayTo(folder: LibraryGroup, tree: List<LibraryGroup>): LibraryItem.PathBar {
        val path = folder.path.orEmpty()
        val above = tree.filter { it.path != null && path.startsWith(it.path + "/") }.sortedBy { it.path!!.length }
        return LibraryItem.PathBar(
            listOf(LibraryItem.PathBar.Part(text.allFolders, null)) + (above + folder).map { LibraryItem.PathBar.Part(it.title, it.key) },
        )
    }

    /**
     * An album's page: its tracks by number (under "Disc 1", "Disc 2" when there is more than one disc), each with the number its file
     * names (a dash where it names none) in place of the cover and its length at the end, then [moreBy], the artist's other albums, as a shelf.
     */
    fun albumPage(album: LibraryGroup, songs: List<Song>, moreBy: List<LibraryGroup>, revision: Long): ListModel {
        val items = ArrayList<LibraryItem>(songs.size + 8)
        items += LibraryItem.Header(sortLabel = null, reversed = false, songCount = songs.size)
        val discs = songs.discs()
        // Who sings is said under every name on an album of several artists, and under none where it is the album's artist throughout.
        val several = bySeveral(songs)
        var disc: Int? = null
        songs.forEachIndexed { i, song ->
            if (discs.isNotEmpty() && song.discNumber != disc) {
                disc = song.discNumber
                val label = disc?.let(text::disc) ?: text.disc(1)
                items += LibraryItem.Section(label, LibraryItem.sectionId(label, 0))
            }
            items += albumSong(song, i, several)
        }
        shelf(items, text.moreBy(album.subtitle.orEmpty()), moreBy.filter { it.key != album.key }.take(SHELF_MAX))
        items += LibraryItem.End
        return ListModel(revision, items, songs)
    }

    /** What an album's page says of it under the artist: the year and the whole length, "2024 | 43:12"; null when neither is known. */
    fun albumInfo(album: LibraryGroup, songs: List<Song>): String? {
        val length = songs.sumOf { it.durationMillis() }
        return listOfNotNull(album.year?.toString(), length.takeIf { it > 0 }?.let(::formatDuration)).joinToString(" | ").ifEmpty { null }
    }

    /** The same as TalkBack reads it, the length in words. */
    fun albumInfoSpoken(album: LibraryGroup, songs: List<Song>): String? {
        val length = songs.sumOf { it.durationMillis() }
        return listOfNotNull(album.year?.toString(), length.takeIf { it > 0 }?.let(text::length)).joinToString(", ").ifEmpty { null }
    }

    /**
     * An artist's songs on their page: by album, each album ([albums]: with the artist's songs on it, in its order) by name under its own
     * head, the songs as that album's page has them; then the songs on no album ([loose]).
     */
    fun artistPage(albums: List<Pair<LibraryGroup, List<Song>>>, loose: List<Song>, revision: Long): ListModel {
        val sorted = albums.sortedWith(compareBy(names) { it.first.title })
        val songs = sorted.flatMap { it.second } + loose
        val items = ArrayList<LibraryItem>(songs.size + sorted.size + 3)
        items += LibraryItem.Header(sortLabel = null, reversed = false, songCount = songs.size)
        var index = 0
        for ((album, own) in sorted) {
            items += LibraryItem.AlbumHead(album)
            val several = bySeveral(own)
            for (song in own) items += albumSong(song, index++, several)
        }
        if (loose.isNotEmpty() && sorted.isNotEmpty()) items += LibraryItem.Section(text.noAlbum, LibraryItem.sectionId(text.noAlbum, 0))
        for (song in loose) items += LibraryItem.SongRow(song, song.artist, index++, LibraryItem.songId(song))
        items += LibraryItem.End
        return ListModel(revision, items, songs)
    }

    /** An artist's albums on their page: the grid of the Albums tab, each with its year. */
    fun artistAlbums(albums: List<LibraryGroup>, order: AlbumSort, revision: Long): ListModel {
        if (albums.isEmpty()) return ListModel(revision, emptyList(), emptyList(), grid = true)
        val items = ArrayList<LibraryItem>(albums.size + 2)
        items += LibraryItem.Header(text.sortName(order), reversed = false, songCount = 0, buttons = false)
        sort.albums(albums, order, false).forEach { items += LibraryItem.Tile(it, it.year?.toString().orEmpty(), LibraryItem.groupId(it.key)) }
        items += LibraryItem.End
        return ListModel(revision, items, emptyList(), grid = true)
    }

    private fun shelf(items: MutableList<LibraryItem>, title: String, albums: List<LibraryGroup>) {
        if (albums.isEmpty()) return
        items += LibraryItem.ShelfTitle(title, LibraryItem.sectionId(title, 2))
        val cards = albums.map {
            ShelfCard("card:${it.key}", CardKind.SQUARE, it.title, it.year?.toString() ?: it.subtitle.orEmpty(), it.artUri, CardTarget.Local(it))
        }
        items += LibraryItem.Shelf("shelf:$title", cards, CardKind.SQUARE, SHELF_ID)
    }

    /**
     * The Favourites tab: [favourites] (newest first, as kept) each with the song on this phone it is (null: no longer here, listed
     * greyed and not played), and the songs liked on the YouTube Music account ([liked], in Liked Music's order; shown, not kept:
     * one already among the favourites shows once, as the favourite), [order]ed. Date added groups the favourites by the month they
     * were added, then the likes (which have no date of OneMusic's) in Liked Music's order under their own heading. [filter]
     * ([FavouriteFilters]): the songs on this phone only (the missing ones and YouTube Music tracks left out), YouTube Music tracks
     * only (likes included), or all. A YouTube Music track is always itself, never missing; [unavailable] ones (offline, not kept on
     * the phone) are dimmed, "Not available offline", and Play and Shuffle leave them out. [offline] with none of the YouTube Music
     * songs on the phone, they are left out altogether under a line saying they need a connection.
     */
    fun favourites(
        favourites: List<Pair<Favourite, Song?>>,
        order: FavouriteSort,
        filter: String,
        revision: Long,
        liked: List<Song> = emptyList(),
        unavailable: (Song) -> Boolean = { false },
        offline: Boolean = false,
    ): ListModel {
        // Two favourites kept under different URIs can be one song now (found again after a move or a restore): one row, both keys.
        val keysOf = HashMap<String, MutableList<String>>()
        val unique = favourites.filter { (fav, song) ->
            song == null || keysOf.getOrPut(song.videoId) { ArrayList(1) }.let { keys -> keys += fav.key; keys.size == 1 }
        }
        val kept = when (filter) {
            FavouriteFilters.PHONE -> unique.filter { it.second != null && !it.first.song.isOnline }
            FavouriteFilters.YOUTUBE -> unique.filter { it.first.song.isOnline }
            else -> unique
        }
        val known = unique.mapTo(HashSet()) { shown(it).videoId }
        val likes = if (filter == FavouriteFilters.PHONE) emptyList() else liked.filter { known.add(it.videoId) }
        val all: List<Fav> = kept.map { Fav(it.first, it.second ?: shown(it).takeIf { _ -> it.first.song.isOnline }, shown(it)) } +
            likes.map { Fav(null, it, it) }
        // Offline with nothing of YouTube Music's on the phone: only the phone's own favourites, and a line saying why.
        val onlineRows = all.filter { it.song != null && it.song.isOnline() }
        val noneReady = offline && onlineRows.isNotEmpty() && onlineRows.all { unavailable(it.song!!) }
        val rows = if (noneReady) all - onlineRows.toSet() else all
        val lead = if (noneReady) listOf(LibraryItem.Caption(text.onlineNeedConnection, ONLINE_NEED_CONNECTION_ID)) else emptyList()
        val sorted = when (order) {
            FavouriteSort.DATE_ADDED -> rows
            FavouriteSort.NAME -> rows.sortedWith(compareBy(names) { it.shown.title })
            FavouriteSort.ARTIST -> rows.sortedWith(compareBy<Fav, String>(names) { it.shown.artist }.thenBy(names) { it.shown.title })
        }
        val songs = sorted.mapNotNull { row -> row.song?.takeUnless(unavailable) }
        val heading: ((Fav) -> Heading) = when (order) {
            FavouriteSort.DATE_ADDED -> { f -> f.fav?.let { month(it.added / 1000) } ?: Heading(text.likedHeading, indexed = false) }
            FavouriteSort.NAME -> { f -> letter(f.shown.title) }
            FavouriteSort.ARTIST -> { f -> letter(f.shown.artist) }
        }
        val header = LibraryItem.Header(text.sortName(order), reversed = false, songCount = songs.size)
        var index = 0
        return build(revision, header, sorted, heading, grid = false, songs = songs, lead = lead) { row, _ ->
            val song = row.song
            when {
                song == null -> missingRow(row.shown, entryId = null).copy(favouriteKeys = listOfNotNull(row.fav?.key))
                unavailable(song) -> LibraryItem.SongRow(
                    song, text.notAvailableOffline, -1, LibraryItem.songId(song),
                    favouriteKeys = row.fav?.let { keysOf[song.videoId] ?: listOf(it.key) }.orEmpty(), liked = row.fav == null, unavailable = true,
                )
                else -> LibraryItem.SongRow(
                    song, song.artist, index++, LibraryItem.songId(song),
                    favouriteKeys = row.fav?.let { keysOf[song.videoId] ?: listOf(it.key) }.orEmpty(), liked = row.fav == null,
                )
            }
        }
    }

    /** A Favourites row: the favourite kept (null: a like of the account's), the song it plays (null: not on this phone), as shown. */
    private class Fav(val fav: Favourite?, val song: Song?, val shown: Song)

    private fun shown(fav: Pair<Favourite, Song?>): Song = fav.second ?: fav.first.song.toSong(text.unknownArtist)

    private fun missingRow(song: Song, entryId: String?) = LibraryItem.SongRow(
        song, text.join(song.artist, text.notOnPhone), -1,
        if (entryId != null) LibraryItem.entryId(entryId) else LibraryItem.groupId("missing:" + song.videoId),
        entryId = entryId, missing = true,
    )

    /** What the Playlists tab says of a smart playlist: its songs now (an empty list leaves it out, except Recently added). */
    data class Smart(val list: SmartList, val songs: List<Song>)

    /**
     * The Playlists tab: the smart playlists as cards side by side, then the user's [playlists] [order]ed (Custom: the order they were
     * dragged into), one line each with how many songs it has. [songsOf] gives a playlist's songs on this phone, for its cover.
     */
    fun playlists(
        playlists: List<Playlist>,
        order: PlaylistSort,
        smart: List<Smart>,
        songsOf: (Playlist) -> List<Song>,
        revision: Long,
        online: List<UserPlaylist> = emptyList(),
        offline: Boolean = false,
        downloaded: (browseId: String) -> Boolean = { false },
    ): ListModel {
        val items = ArrayList<LibraryItem>(playlists.size + online.size + 3)
        items += LibraryItem.Header(text.sortName(order), reversed = false, songCount = 0, buttons = false)
        val cards = smart.filter { it.list == SmartList.RECENTLY_ADDED || it.songs.isNotEmpty() }.map { (list, songs) ->
            val count = text.songs(songs.size)
            LibraryItem.PlaylistRow(list.key, text.smartTitle(list), count, covers(songs), LibraryItem.groupId(list.key), smart = list, count = count)
        }
        if (cards.isNotEmpty()) items += LibraryItem.Cards(cards)
        val sorted = when (order) {
            PlaylistSort.CUSTOM -> playlists
            PlaylistSort.MODIFIED -> playlists.sortedByDescending { it.modified }
            PlaylistSort.NAME -> playlists.sortedWith(compareBy(names) { it.title })
        }
        val rows = ArrayList<LibraryItem.PlaylistRow>(sorted.size + online.size)
        for (playlist in sorted) {
            val count = text.songs(playlist.entries.size)
            rows += LibraryItem.PlaylistRow(
                playlist.id, playlist.title, text.join(text.playlistWord, count), covers(playlist, songsOf(playlist)),
                LibraryItem.groupId(playlist.id), playlistId = playlist.id, count = count,
            )
        }
        // The account's playlists with OneMusic's, each marked as YouTube Music's: by name among them, else after them in the account's order.
        for (playlist in online.distinctBy { it.playlistId }) {
            val key = ONLINE_PLAYLIST_PREFIX + playlist.browseId
            val songs = songCountOf(playlist.subtitle)
            rows += LibraryItem.PlaylistRow(
                key, playlist.title, text.youTubePlaylist(songs),
                listOfNotNull(playlist.thumbnailUrl.artworkAt(ROW_ART_PX)), LibraryItem.groupId(key),
                online = playlist.browseId, unavailable = offline && !downloaded(playlist.browseId), count = songs?.let(text::songs).orEmpty(),
            )
        }
        items += if (order == PlaylistSort.NAME) rows.sortedWith(compareBy(names) { it.title }) else rows
        if (rows.isEmpty()) items += LibraryItem.Nothing(text.noPlaylists)
        items += LibraryItem.End
        return ListModel(revision, items, emptyList())
    }

    /** The pictures of [playlist], whose songs are [songs]: its own first, if it has one. */
    fun covers(playlist: Playlist, songs: List<Song>): List<String> = (listOfNotNull(playlist.cover) + covers(songs)).distinct().take(4)

    /** Up to four different covers of [songs]: the first is a playlist's picture. */
    fun covers(songs: List<Song>): List<String> = songs.asSequence().mapNotNull { it.thumbnailUrl }.distinct().take(4).toList()

    /**
     * A playlist's page: its entries in its order, each with the song on this phone it is ([resolved], null: no longer here, greyed). Play
     * and Shuffle take the songs that are here.
     */
    fun playlistPage(playlist: Playlist, resolved: List<Song?>, revision: Long, unavailable: (Song) -> Boolean = { false }): ListModel {
        val items = ArrayList<LibraryItem>(resolved.size + 3)
        val songs = resolved.filterNotNull().filterNot(unavailable)
        items += LibraryItem.Header(sortLabel = null, reversed = false, songCount = songs.size)
        var index = 0
        playlist.entries.forEachIndexed { i, entry ->
            val song = resolved.getOrNull(i)
            items += if (song != null && unavailable(song)) {
                // Offline, a YouTube Music song not on the phone: dimmed, and Play leaves it out.
                LibraryItem.SongRow(song, text.notAvailableOffline, -1, LibraryItem.entryId(entry.entryId), entryId = entry.entryId, unavailable = true)
            } else if (song != null) {
                LibraryItem.SongRow(song, song.artist, index++, LibraryItem.entryId(entry.entryId), entryId = entry.entryId)
            } else {
                missingRow(entry.song.toSong(text.unknownArtist), entry.entryId)
            }
        }
        items += LibraryItem.End
        return ListModel(revision, items, songs)
    }

    /**
     * A smart playlist's page: its songs in its own order, under [headingOf]'s headings where it has any, after its [cards]. Offline, the
     * [unavailable] ones are dimmed and Play leaves them out.
     */
    fun smartPage(
        songs: List<Song>,
        revision: Long,
        unavailable: (Song) -> Boolean = { false },
        cards: List<LibraryItem.TopCard> = emptyList(),
        headingOf: (Song) -> String? = { null },
    ): ListModel {
        val playable = songs.filterNot(unavailable)
        val items = ArrayList<LibraryItem>(songs.size + 2)
        if (cards.isNotEmpty() && songs.isNotEmpty()) items += LibraryItem.TopCards(cards)
        items += LibraryItem.Header(sortLabel = null, reversed = false, songCount = playable.size)
        var index = 0
        var under: String? = null
        songs.forEach { song ->
            headingOf(song)?.takeIf { it != under }?.let { heading ->
                under = heading
                items += LibraryItem.Section(heading, LibraryItem.sectionId(heading, 0))
            }
            items += if (unavailable(song)) LibraryItem.SongRow(song, text.notAvailableOffline, -1, LibraryItem.songId(song), unavailable = true)
            else LibraryItem.SongRow(song, song.artist, index++, LibraryItem.songId(song))
        }
        items += LibraryItem.End
        return ListModel(revision, items, playable)
    }

    /** A folder's row: its whole path; in a tree, which shows where it is, how many folders ([inside]) and songs it holds. */
    fun folderRow(folder: LibraryGroup, inside: ((LibraryGroup) -> Int)? = null): LibraryItem.GroupRow {
        val songs = text.songs(folder.songCount)
        val line = if (inside == null) folder.subtitle ?: songs else inside(folder).let { if (it > 0) text.join(text.folders(it), songs) else songs }
        return LibraryItem.GroupRow(folder, line, LibraryItem.groupId(folder.key))
    }

    /** The line of a song that was looked for: its artist and its album. */
    fun songSubtitle(song: Song): String {
        val album = song.albumName?.takeIf { it.isNotBlank() } ?: return song.artist
        return text.join(song.artist, album)
    }

    /** Whether not all of an album's [songs] say the same artist. */
    private fun bySeveral(songs: List<Song>) = songs.distinctBy { it.artist.lowercase() }.size > 1

    /** A song under its album: with the number its file names, its length at the end, and the artist only on an album of [several]. */
    private fun albumSong(song: Song, index: Int, several: Boolean) = LibraryItem.SongRow(
        song, if (several) song.artist else "", index, LibraryItem.songId(song),
        number = song.trackNumber?.takeIf { it > 0 }?.toString() ?: NO_NUMBER, length = song.durationText.orEmpty(),
    )

    private fun letter(name: String) = Heading(letters.label(name), indexed = true)

    private fun month(epochSeconds: Long?): Heading {
        val month = LibrarySort.monthAdded(epochSeconds)
        return Heading(if (month == null) text.noDate else text.month(month), indexed = false)
    }

    /**
     * The items of a sorted list: the [header], then each [heading]'s run of [rows] under its heading (list) or straight on (grid),
     * then the end gap. The index takes the indexed headings when there are [INDEX_MIN_ROWS] rows or more.
     */
    private inline fun <T> build(
        revision: Long,
        header: LibraryItem.Header,
        rows: List<T>,
        noinline heading: ((T) -> Heading)?,
        grid: Boolean,
        songs: List<Song>,
        lead: List<LibraryItem> = emptyList(),
        row: (T, Int) -> LibraryItem,
    ): ListModel {
        val items = ArrayList<LibraryItem>(rows.size + 2 + lead.size + if (heading == null || grid) 0 else rows.size / 4)
        items += header
        items += lead
        val labels = ArrayList<String>()
        val starts = ArrayList<Int>()
        var last: Heading? = null
        val occurrences = HashMap<String, Int>()
        rows.forEachIndexed { index, value ->
            if (heading != null) {
                val current = heading(value)
                if (current != last) {
                    if (current.indexed) {
                        labels += current.label
                        starts += items.size
                    }
                    // A letter has no heading of its own: the names say it, and the index names it while the list scrolls.
                    if (!grid && !current.indexed) {
                        val occurrence = occurrences.getOrDefault(current.label, 0)
                        occurrences[current.label] = occurrence + 1
                        items += LibraryItem.Section(current.label, LibraryItem.sectionId(current.label, occurrence))
                    }
                    last = current
                }
            }
            items += row(value, index)
        }
        items += LibraryItem.End
        // A letter that comes back after another (a name the collator places away from its letter) keeps its first place only.
        val seen = HashSet<String>()
        val keep = labels.indices.filter { seen.add(labels[it]) }
        val indexed = rows.size >= INDEX_MIN_ROWS && keep.size > 1
        return ListModel(
            revision = revision,
            items = items,
            songs = songs,
            indexLabels = if (indexed) keep.map { labels[it] } else emptyList(),
            indexStarts = if (indexed) IntArray(keep.size) { starts[keep[it]] } else IntArray(0),
            grid = grid,
        )
    }

    companion object {
        /** A list shows the A-Z index from this many rows. */
        const val INDEX_MIN_ROWS = 30

        /** Albums a page's shelf shows at most. */
        const val SHELF_MAX = 10

        /** An album song's number where its file names none. */
        const val NO_NUMBER = "-"

        /** Favourites' line offline when none of its YouTube Music songs is on the phone. */
        const val ONLINE_NEED_CONNECTION_ID = -31L

        /** The number of songs a YouTube Music playlist's line gives ("Playlist • You • 34 songs"): its last number; null if none. */
        fun songCountOf(line: String): Int? {
            val part = line.split(" • ").lastOrNull { part -> part.any(Char::isDigit) } ?: return null
            return part.filter(Char::isDigit).toIntOrNull()
        }

        /** The key of a YouTube Music playlist's row on the Playlists tab (its browse id after this). */
        const val ONLINE_PLAYLIST_PREFIX = "online-playlist:"
        private const val SHELF_ID = -5L
    }
}
