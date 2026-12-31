package com.fahadali.onemusic.ui.player.now

import android.content.Context
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus

/**
 * Keeps what the open Stream details shows in its place. A song comes in parts, and then all of it is there: figures would come and go
 * with every part, and half the sheet at the end. Here what it has once shown of a song stays for as long as it shows that song, with the
 * figure it last had: the speed becomes the last speed, what is loaded ahead becomes all of it.
 *
 * The next song has the same places while it is being found, with nothing in them yet; once it is known how it plays, what does not apply
 * to it goes, all at once.
 */
class SteadyDetails(context: Context) {
    private val blank = context.getString(R.string.stream_details_blank)
    private val speed = context.getString(R.string.stream_details_speed)
    private val lastSpeed = context.getString(R.string.stream_details_last_speed)
    private val all = context.getString(R.string.stream_tile_all)

    private var song: String? = null
    private val tiles = HashMap<Int, StreamDetailsContent.Item>()
    private val rows = HashMap<Int, StreamDetailsContent.Item>()

    /** The song the graph is of. */
    private var graphed: String? = null

    /** What to show for [st], which on its own would be [now]. */
    fun of(st: StreamStatus, now: StreamDetailsContent): StreamDetailsContent {
        val plays = st.phase != StreamPhase.NONE && !st.phase.loading && !StreamDetailsContent.unsure(st)
        if (st.mediaId != song) {
            song = st.mediaId
            for (held in listOf(tiles, rows)) held.replaceAll { _, item -> item.copy(value = blank) }
            tiles.computeIfPresent(R.string.stream_details_speed) { _, item -> item.copy(label = speed) }
        }
        if (plays) {
            // Places another song left, with nothing for this one.
            for (held in listOf(tiles, rows)) held.values.removeAll { it.value == blank }
        }
        // Nothing comes any more: that was the last speed. Of a song that has none, being all there is no news.
        val whole = st.phase == StreamPhase.SAVED || st.phase == StreamPhase.DOWNLOADED || st.phase == StreamPhase.LOCAL
        if (plays && now.tiles.none { it.key == R.string.stream_details_speed }) {
            tiles.computeIfPresent(R.string.stream_details_speed) { _, item -> item.copy(label = lastSpeed) }
        }
        if (whole) {
            if (R.string.stream_details_speed in tiles) tiles.computeIfPresent(R.string.stream_details_ahead) { _, item -> item.copy(value = all) }
            else tiles.remove(R.string.stream_details_ahead)
        }
        now.tiles.associateByTo(tiles) { it.key }
        now.rows.associateByTo(rows) { it.key }
        if (now.graph) graphed = st.mediaId
        val graph = now.graph || graphed != null && (graphed == st.mediaId || !plays)
        return StreamDetailsContent(
            now.hero, now.subline, StreamDetailsContent.TILES.mapNotNull(tiles::get), graph, StreamDetailsContent.ROWS.mapNotNull(rows::get),
        )
    }
}
