package com.fahadali.onemusic.ui.search

import android.content.res.Resources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.search.SearchKind

/** [SearchText] from the app's strings. */
class ResourceSearchText(private val res: Resources) : SearchText {

    override fun heading(filter: SearchFilter): String = res.getString(labelRes(filter))

    override fun seeAll(filter: SearchFilter, count: Int): String {
        val plural = when (filter) {
            SearchFilter.ALBUMS -> R.plurals.search_see_all_albums
            SearchFilter.ARTISTS -> R.plurals.search_see_all_artists
            SearchFilter.FOLDERS -> R.plurals.search_see_all_folders
            SearchFilter.PLAYLISTS -> R.plurals.search_see_all_playlists
            else -> R.plurals.search_see_all_songs
        }
        return res.getQuantityString(plural, count, count)
    }

    override val recentHeading: String = res.getString(R.string.search_recent)
    override val clearAll: String = res.getString(R.string.search_clear_all)
    override val recentsEmpty: String = res.getString(R.string.search_recents_empty)
    override val recentsOff: String = res.getString(R.string.search_recents_off)

    override val videoWord: String = res.getString(R.string.search_kind_video)
    override val topHeading: String = res.getString(R.string.search_top_result)
    override val phoneHeading: String = res.getString(R.string.search_on_phone)
    override val suggestionsHeading: String = res.getString(R.string.search_suggestions)
    override val browseHeading: String = res.getString(R.string.search_browse)
    override fun showAll(heading: String): String = res.getString(R.string.ytm_show_all_description, heading)
    override val offlineCaption: String = res.getString(R.string.search_offline_line)
    override val downloadedHeading: String = res.getString(R.string.search_downloaded_heading)
    override val onlineFailed: String = res.getString(R.string.search_online_failed)
    override val moreFailed: String = res.getString(R.string.search_more_failed)
    override val retry: String = res.getString(R.string.ytm_try_again)

    override fun browseLink(link: SearchLink): String = res.getString(
        when (link) {
            SearchLink.CHARTS -> R.string.ytm_chip_charts
            SearchLink.MOODS -> R.string.ytm_chip_moods
            SearchLink.NEW_RELEASES -> R.string.ytm_chip_new_releases
        },
    )

    override fun moreFor(title: String): String = res.getString(R.string.row_more, title)

    override fun kind(kind: SearchKind): String = res.getString(
        when (kind) {
            SearchKind.TRACK, SearchKind.QUERY -> R.string.search_kind_song
            SearchKind.ALBUM -> R.string.search_kind_album
            SearchKind.ARTIST -> R.string.search_kind_artist
            SearchKind.FOLDER -> R.string.search_kind_folder
            SearchKind.PLAYLIST -> R.string.search_kind_playlist
            SearchKind.BROWSE -> R.string.search_kind_online
        },
    )

    companion object {
        /** A filter tab's label, which is also its kind's heading. */
        fun labelRes(filter: SearchFilter): Int = when (filter) {
            SearchFilter.ALL -> R.string.search_filter_all
            SearchFilter.PHONE -> R.string.search_on_phone
            SearchFilter.SONGS -> R.string.search_songs
            SearchFilter.VIDEOS -> R.string.search_videos
            SearchFilter.ALBUMS -> R.string.search_albums
            SearchFilter.ARTISTS -> R.string.search_artists
            SearchFilter.FOLDERS -> R.string.search_folders
            SearchFilter.PLAYLISTS -> R.string.search_playlists
            SearchFilter.LIBRARY -> R.string.search_library
        }
    }
}
