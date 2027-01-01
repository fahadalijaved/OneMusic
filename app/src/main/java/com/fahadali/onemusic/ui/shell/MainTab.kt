package com.fahadali.onemusic.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.fahadali.onemusic.R

/**
 * The main screen's tabs, in their default order. [id] is what Manage tabs stores; it never changes. Entries are only appended: the
 * ordinal is the pager's stable item id. [visibleByDefault] = shown on a new install (and when the tab is new to an install).
 * [needsMusicAccess]: the tab lists the phone's own music, so it can show nothing without the music permission.
 */
enum class MainTab(
    val id: String,
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val iconRes: Int,
    /** The icon while the tab is the open one, where it has only an icon to say so (the side menu). */
    @param:DrawableRes val openIconRes: Int,
    @param:StringRes val emptyTitleRes: Int,
    @param:StringRes val emptyTextRes: Int,
    val visibleByDefault: Boolean = true,
    val needsMusicAccess: Boolean = false,
) {
    YOUTUBE_MUSIC(
        "youtube_music", R.string.tab_youtube_music, dev.oneuiproject.oneui.R.drawable.ic_oui_listen_outline,
        dev.oneuiproject.oneui.R.drawable.ic_oui_listen,
        R.string.empty_youtube_music_title, R.string.empty_youtube_music_text,
    ),
    FAVORITES(
        "favorites", R.string.tab_favorites, dev.oneuiproject.oneui.R.drawable.ic_oui_heart_outline,
        dev.oneuiproject.oneui.R.drawable.ic_oui_heart,
        R.string.empty_favorites_title, R.string.empty_favorites_text,
    ),
    PLAYLISTS(
        "playlists", R.string.tab_playlists, R.drawable.ic_playlist_outline,
        R.drawable.ic_playlist_filled,
        R.string.empty_playlists_title, R.string.empty_playlists_line,
    ),
    TRACKS(
        "tracks", R.string.tab_tracks, dev.oneuiproject.oneui.R.drawable.ic_oui_audio_outline,
        dev.oneuiproject.oneui.R.drawable.ic_oui_audio,
        R.string.empty_tracks_title, R.string.empty_tracks_text, needsMusicAccess = true,
    ),
    ALBUMS(
        "albums", R.string.tab_albums, R.drawable.ic_album_outline,
        R.drawable.ic_album_filled,
        R.string.empty_albums_title, R.string.empty_tracks_text, needsMusicAccess = true,
    ),
    ARTISTS(
        "artists", R.string.tab_artists, dev.oneuiproject.oneui.R.drawable.ic_oui_contact_outline,
        dev.oneuiproject.oneui.R.drawable.ic_oui_contact,
        R.string.empty_artists_title, R.string.empty_tracks_text, needsMusicAccess = true,
    ),
    FOLDERS(
        "folders", R.string.tab_folders, dev.oneuiproject.oneui.R.drawable.ic_oui_folder_outline,
        dev.oneuiproject.oneui.R.drawable.ic_oui_folder,
        R.string.empty_folders_title, R.string.empty_tracks_text, needsMusicAccess = true,
    ),

    /** YouTube Music's Explore (new releases, moods and genres) as a tab of its own: off unless turned on in Manage tabs. */
    EXPLORE(
        "explore", R.string.tab_explore, dev.oneuiproject.oneui.R.drawable.ic_oui_news_outline,
        dev.oneuiproject.oneui.R.drawable.ic_oui_news,
        R.string.empty_explore_title, R.string.empty_explore_text, visibleByDefault = false,
    ),

    /** The Downloads page as a tab of its own (what plays offline, at hand): off unless turned on in Manage tabs. */
    DOWNLOADS(
        "downloads", R.string.downloads_title, dev.oneuiproject.oneui.R.drawable.ic_oui_download,
        dev.oneuiproject.oneui.R.drawable.ic_oui_download,
        R.string.downloads_empty_title, R.string.downloads_empty_text, visibleByDefault = false,
    ),

    /** The phone's songs by the genre their files name: off unless turned on in Manage tabs. */
    GENRES(
        "genres", R.string.tab_genres, R.drawable.ic_genre_outline,
        R.drawable.ic_genre_filled,
        R.string.empty_genres_title, R.string.empty_genres_text, visibleByDefault = false, needsMusicAccess = true,
    ),

    /** The phone's songs by who wrote them, as their files say: off unless turned on in Manage tabs. */
    COMPOSERS(
        "composers", R.string.tab_composers, R.drawable.ic_composer_outline,
        R.drawable.ic_composer_filled,
        R.string.empty_composers_title, R.string.empty_composers_text, visibleByDefault = false, needsMusicAccess = true,
    ),
    SPOTIFY(
        "spotify", R.string.spotify_tab, R.drawable.ic_music_import,
        R.drawable.ic_music_import,
        R.string.spotify_library, R.string.spotify_description, visibleByDefault = false,
    );

    companion object {
        // Pager IDs are ordinals, so keep the new entry at the end of the enum.
        val defaultOrder = entries.toMutableList().apply { remove(SPOTIFY); add(1, SPOTIFY) }.toList()
        fun byId(id: String?): MainTab? = entries.firstOrNull { it.id == id }
    }
}
