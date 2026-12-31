package com.fahadali.onemusic.engine.playback.stream

import android.net.Uri
import androidx.media3.datasource.DataSpec

/**
 * Where the real stream behind one of OneMusic's own addresses comes from. The data source chain asks the first source that
 * [handles] an address, on Media3's loader thread, the moment it needs bytes the song cache does not hold.
 *
 * YouTube is the only source so far ([YouTubeResolver]); a later source plugs in here without the chain changing.
 */
interface StreamSource {

    /** Whether this source answers for [uri]. */
    fun handles(uri: Uri): Boolean

    /**
     * [spec] pointed at the real stream, with the request headers it needs. Runs on the loader thread and may block. Throws
     * [UnplayableException] for a track no retry can play, an [java.io.IOException] for anything that might pass.
     */
    fun resolve(spec: DataSpec): DataSpec
}
