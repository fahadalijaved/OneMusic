package com.fahadali.onemusic.engine.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.queue.contextCycleId

/**
 * A song whose info was edited while the queue holds it: its rows take the new title, artist, album and cover. When the bytes of its
 * file have moved too, a player that has it open would read the wrong ones: the song playing is opened again where it is, and the next
 * one, which is loaded ahead, is put in anew.
 */
object EditedSong {

    fun apply(player: Player, song: Song, fileMoved: Boolean) {
        // The list shuffle goes back to, when that is off again.
        if (QueueShuffle.canonicalContext.any { it.mediaId == song.videoId }) {
            QueueShuffle.canonicalContext = QueueShuffle.canonicalContext.map { if (it.mediaId == song.videoId) edited(it, song) else it }
        }
        val current = player.currentMediaItemIndex
        val next = player.nextMediaItemIndex
        var playing = false
        for (index in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(index)
            if (item.mediaId != song.videoId) continue
            val edited = edited(item, song)
            when {
                index == current -> {
                    playing = true
                    player.replaceMediaItem(index, edited)
                }
                index == next && fileMoved -> {
                    player.removeMediaItem(index)
                    player.addMediaItem(index, edited)
                }
                else -> player.replaceMediaItem(index, edited)
            }
        }
        if (playing && fileMoved && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED) {
            // Stopping keeps the place in the song, and whether it plays.
            player.stop()
            player.prepare()
        }
    }

    /** [item] with [song]'s info; its place in the queue goes with it. */
    private fun edited(item: MediaItem, song: Song): MediaItem {
        val info = item.mediaMetadata.buildUpon()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.albumName)
            .setArtworkUri(song.thumbnailUrl?.toUri())
            .build()
        val row = item.buildUpon().setMediaMetadata(info).build()
        return QueueShuffle.withQueueMetadata(row, item.queueEntryId, item.canonicalIndex, item.queueTier, item.contextCycleId)
    }
}
