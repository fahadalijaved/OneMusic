package com.fahadali.onemusic.lyrics

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.ServiceHost

/**
 * The live lyrics where the song's name stands on the system's media controls: the notification, the lock screen, One UI's Now Bar and its
 * chip in the status bar, which let a long line scroll by. While nobody sings it is the song's name again, and the song itself keeps its
 * name all the time: watches and other programs read that one. Not while a car shows it.
 */
class LiveLyricsTitle(private val host: ServiceHost) : LiveLyrics.Sink {

    override fun ready() = true

    override suspend fun show(song: Song, step: LiveLyricsSteps.Step): Boolean = host.sayForTitle(step.piece)

    override fun songChanged() = clear()

    override fun clear() {
        host.sayForTitle(null)
    }
}
