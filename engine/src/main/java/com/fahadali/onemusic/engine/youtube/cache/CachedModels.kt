package com.fahadali.onemusic.engine.youtube.cache

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.engine.model.isYouTubeThumbnailHost
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import kotlinx.serialization.Serializable

// The cache's own small copies of the online models: only the fields a screen needs to show a page again, so the models stay as
// they are (and R8 keeps only these). Art is stored already sized ([sized]), so a cold start asks Coil for the very URL it cached.

/** [url] sized to [px], unless it is a video still: YouTube has no larger still for some uploads, so those stay as given. */
internal fun sized(url: String?, px: Int): String? =
    if (url == null || isYouTubeThumbnailHost(url)) url else url.artworkAt(px)

@Serializable
data class CachedCard(
    val title: String,
    val subtitle: String = "",
    val art: String? = null,
    val videoId: String? = null,
    val browseId: String? = null,
    val video: Boolean = false,
) {
    fun toModel() = ShelfItem(title, subtitle, art, videoId, browseId, isVideo = video)

    companion object {
        fun from(item: ShelfItem, artPx: Int) =
            CachedCard(item.title, item.subtitle, sized(item.thumbnailUrl, artPx), item.videoId, item.browseId, item.isVideo)
    }
}

@Serializable
data class CachedShelf(
    val title: String,
    val cards: List<CachedCard>,
    val subtitle: String = "",
    val moreBrowseId: String? = null,
    val moreParams: String? = null,
    /** [ShelfLayout]'s name; an unknown one reads as cards. */
    val layout: String = ShelfLayout.CARDS.name,
) {
    fun toModel() = HomeShelf(
        title = title,
        items = cards.map { it.toModel() },
        subtitle = subtitle,
        moreBrowseId = moreBrowseId,
        moreParams = moreParams,
        layout = ShelfLayout.entries.firstOrNull { it.name == layout } ?: ShelfLayout.CARDS,
    )

    companion object {
        fun from(shelf: HomeShelf, artPx: Int, maxCards: Int = Int.MAX_VALUE) = CachedShelf(
            title = shelf.title,
            cards = shelf.items.take(maxCards).map { CachedCard.from(it, artPx) },
            subtitle = shelf.subtitle,
            moreBrowseId = shelf.moreBrowseId,
            moreParams = shelf.moreParams,
            layout = shelf.layout.name,
        )
    }
}

@Serializable
data class CachedSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val art: String? = null,
    val duration: String? = null,
    val artistId: String? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val video: Boolean = false,
    val setVideoId: String? = null,
    val explicit: Boolean? = null,
) {
    fun toModel() = Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = art,
        durationText = duration,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName,
        isVideo = video,
        setVideoId = setVideoId,
        isExplicit = explicit,
    )

    companion object {
        fun from(song: Song, artPx: Int) = CachedSong(
            videoId = song.videoId,
            title = song.title,
            artist = song.artist,
            art = sized(song.thumbnailUrl, artPx),
            duration = song.durationText,
            artistId = song.artistId,
            albumId = song.albumId,
            albumName = song.albumName,
            video = song.isVideo,
            setVideoId = song.setVideoId,
            explicit = song.isExplicit,
        )
    }
}

/** An opened album, playlist or artist page: its header and first songs, kept for an instant reopen and an offline view. */
@Serializable
data class CachedPage(
    val browseId: String,
    /** The opaque key of the account it was fetched for ([AccountKeys]). */
    val account: String,
    /** [BrowseType]'s name. */
    val type: String,
    val title: String,
    val subtitle: String = "",
    val art: String? = null,
    val songs: List<CachedSong> = emptyList(),
    val shelves: List<CachedShelf> = emptyList(),
    val description: String? = null,
    val savedAt: Long = 0L,
    val monthly: String? = null,
    val moreSongs: String? = null,
    val artistId: String? = null,
    val footer: String? = null,
) {
    fun toModel() = DetailPage(
        browseId = browseId,
        title = title,
        subtitle = subtitle,
        thumbnailUrl = art,
        songs = UiState.Success(songs.map { it.toModel() }),
        type = BrowseType.entries.firstOrNull { it.name == type } ?: BrowseType.OTHER,
        sections = shelves.map { it.toModel() },
        description = description,
        monthlyListenerCount = monthly,
        moreSongsBrowseId = moreSongs,
        artistId = artistId,
        footer = footer,
    )

    companion object {
        fun from(page: DetailPage, account: String, savedAt: Long, artPx: Int, rowArtPx: Int) = CachedPage(
            browseId = page.browseId,
            account = account,
            type = page.type.name,
            title = page.title,
            subtitle = page.subtitle,
            art = sized(page.thumbnailUrl, artPx),
            songs = (page.songs as? UiState.Success)?.data.orEmpty().take(OnlineCache.PAGE_SONGS).map { CachedSong.from(it, rowArtPx) },
            shelves = page.sections.take(OnlineCache.HOME_SHELVES).map { CachedShelf.from(it, artPx, OnlineCache.SHELF_CARDS) },
            description = page.description,
            savedAt = savedAt,
            monthly = page.monthlyListenerCount,
            moreSongs = page.moreSongsBrowseId,
            artistId = page.artistId,
            footer = page.footer,
        )
    }
}

@Serializable
data class CachedPlaylist(val playlistId: String, val title: String, val subtitle: String = "", val art: String? = null) {
    fun toModel() = UserPlaylist(playlistId, title, subtitle, art)

    companion object {
        fun from(playlist: UserPlaylist, artPx: Int) =
            CachedPlaylist(playlist.playlistId, playlist.title, playlist.subtitle, sized(playlist.thumbnailUrl, artPx))
    }
}

/** One account's library as last pulled. */
@Serializable
data class CachedLibrary(
    val account: String = "",
    val savedAt: Long = 0L,
    val liked: List<CachedSong> = emptyList(),
    /** [liked] is the whole liked list, not only its first page. */
    val likedComplete: Boolean = false,
    val librarySongs: List<CachedSong> = emptyList(),
    val playlists: List<CachedPlaylist> = emptyList(),
    /** The saved playlists, albums, artists and other collections, a shelf each. */
    val shelves: List<CachedShelf> = emptyList(),
)

@Serializable
data class CachedHome(
    val account: String = "",
    val savedAt: Long = 0L,
    val shelves: List<CachedShelf> = emptyList(),
    val moods: List<CachedMood> = emptyList(),
)

@Serializable
data class CachedMood(val title: String, val browseId: String, val params: String? = null, val art: String? = null, val stripe: Long? = null) {
    fun toModel() = MoodGenre(title, browseId, params, art, stripe)

    companion object {
        fun from(mood: MoodGenre, artPx: Int) = CachedMood(mood.title, mood.browseId, mood.params, sized(mood.thumbnailUrl, artPx), mood.stripeColor)
    }
}

@Serializable
data class CachedMoodSection(val title: String, val moods: List<CachedMood>) {
    fun toModel() = MoodGenreSection(title, moods.map { it.toModel() })

    companion object {
        fun from(section: MoodGenreSection, artPx: Int) = CachedMoodSection(section.title, section.items.map { CachedMood.from(it, artPx) })
    }
}

@Serializable
data class CachedCharts(val country: String, val savedAt: Long = 0L, val shelves: List<CachedShelf> = emptyList())

@Serializable
data class CachedExplore(
    val savedAt: Long = 0L,
    val sections: List<CachedMoodSection> = emptyList(),
    val shelves: List<CachedShelf> = emptyList(),
    /** The charts first page per country, newest first, [OnlineCache.CHART_COUNTRIES] at most. */
    val charts: List<CachedCharts> = emptyList(),
)

@Serializable
data class CachedPages(val pages: List<CachedPage> = emptyList())
