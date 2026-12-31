package com.fahadali.onemusic.ui.downloads

import android.content.res.Resources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.library.list.LibraryItem

/** The words of the "Also ready offline" group (from resources in the app, plain in tests). */
interface AlsoReadyText {
    val heading: String get() = "Also ready offline"
    val downloadAll: String get() = "Download all"

    /** "142 songs · from your listening" */
    fun summary(count: Int): String = if (count == 1) "1 song · from your listening" else "$count songs · from your listening"
    val show: String get() = "Show"
    val hide: String get() = "Hide"

}

/** [AlsoReadyText] from the app's resources. */
class ResourceAlsoReadyText(private val res: Resources) : AlsoReadyText {
    override val heading: String get() = res.getString(R.string.also_ready_heading)
    override val downloadAll: String get() = res.getString(R.string.also_ready_download_all)
    override fun summary(count: Int): String = res.getQuantityString(R.plurals.also_ready_summary, count, count)
    override val show: String get() = res.getString(R.string.also_ready_show)
    override val hide: String get() = res.getString(R.string.also_ready_hide)
}

/**
 * "Also ready offline": the YouTube Music songs whole in the song cache that were never downloaded. They play with no connection
 * like downloads do, so the Downloads page and the Downloaded smart list show them in a group of their own, apart from the downloads:
 * the heading with Download all (they become downloads, kept for good), a line "142 songs · from your listening" with Show / Hide,
 * and the songs themselves while it is open (closed at first: the downloads are what the page is about).
 *
 * The songs' rows are [LibraryItem.SongRow.online] rows: a tap plays [songs] from that row (the page's own Play and Shuffle stay the
 * downloads').
 */
object AlsoReady {

    val HEADING_ID = LibraryItem.groupId("also_ready:heading")
    val TOGGLE_ID = LibraryItem.groupId("also_ready:toggle")

    /** The group's rows for [songs] (none when there are none); [open]: the songs listed. */
    fun items(songs: List<Song>, open: Boolean, text: AlsoReadyText): List<LibraryItem> {
        if (songs.isEmpty()) return emptyList()
        val items = ArrayList<LibraryItem>(if (open) songs.size + 2 else 2)
        items += LibraryItem.SectionAction(text.heading, text.downloadAll, HEADING_ID)
        items += LibraryItem.Status(text.summary(songs.size), if (open) text.hide else text.show, TOGGLE_ID)
        if (open) {
            songs.forEachIndexed { i, song ->
                items += LibraryItem.SongRow(song, song.artist, i, rowId(song), online = true)
            }
        }
        return items
    }

    /** A song's row id in the group (never one of a download's: a song is either downloaded or in this group). */
    fun rowId(song: Song): Long = LibraryItem.groupId("also_ready:" + song.videoId)
}
