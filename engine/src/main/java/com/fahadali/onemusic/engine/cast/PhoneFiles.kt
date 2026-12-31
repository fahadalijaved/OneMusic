package com.fahadali.onemusic.engine.cast

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri

/** What is inside the file at [uri], as far as this phone can tell: a file that ends in .m4a may be AAC, which TVs play, or Apple Lossless, which they do not. */
internal fun insideOf(context: Context, uri: Uri): CastSync.Inside {
    val reader = MediaExtractor()
    return try {
        reader.setDataSource(context, uri, null)
        val sound = (0 until reader.trackCount).map(reader::getTrackFormat).firstOrNull { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        CastSync.Inside(sound?.getString(MediaFormat.KEY_MIME), sound?.takeIf { it.containsKey(MediaFormat.KEY_SAMPLE_RATE) }?.getInteger(MediaFormat.KEY_SAMPLE_RATE) ?: 0)
    } catch (_: Exception) {
        CastSync.Inside(null, 0)
    } finally {
        reader.release()
    }
}
