package com.fahadali.onemusic.engine.playback.queue

/**
 * What the queue page offers to undo after a removal or a clear: [token] names the edit for
 * [com.fahadali.onemusic.engine.playback.SessionCommands.QUEUE_UNDO], [message] is what the snackbar says. Process-local and
 * latest-only (published through [com.fahadali.onemusic.engine.playback.PlaybackRuntime.QUEUE_UNDO_NOTICE]); never stored.
 */
data class QueueUndoNotice(val token: String, val message: String)
