package com.fahadali.onemusic.ui.player.lyrics

/** Where the lyrics stand for a song position: earlier by the offset (a positive offset shows each line later), never below 0. */
fun adjustedLyricsPosition(positionMs: Long, offsetMs: Int): Long = (positionMs - offsetMs.toLong()).coerceAtLeast(0L)

/** Where the song is sought to for a lyric line: the line's time plus the offset, never below 0. */
fun adjustedLyricsSeekTarget(lineTimeMs: Long, offsetMs: Int): Long = (lineTimeMs + offsetMs.toLong()).coerceAtLeast(0L)
