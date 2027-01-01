package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.request.placeholder
import coil3.request.target
import coil3.toBitmap
import com.fahadali.onemusic.engine.model.PLAYER_ART_MEMORY_CACHE_KEY_EXTRA
import com.fahadali.onemusic.engine.model.PLAYER_ART_PX

/**
 * One cover request of the full player: [url] at [PLAYER_ART_PX], under its own memory-cache identity (a list's small thumbnail of
 * the same cover never stands in for it). [lastCover], the cover on screen before it, stays until it has loaded, and is replaced at once.
 */
class PlayerArtwork(val url: String, context: Context, val lastCover: MemoryCache.Key? = null) {
    val request: ImageRequest = playerCoverRequest(context, url)
        .apply { if (lastCover != null) placeholderMemoryCacheKey(lastCover) }
        .crossfade(false)
        .build()

    companion object {
        /** How often a cover that failed to load is tried again, and after how long: a moment's hiccup, not a missing file. */
        const val ART_RETRIES = 3
        const val ART_RETRY_DELAY_MS = 1_500L
    }
}

/** The full player's cover request for [url], before the hold-over: the size and the memory-cache identity. */
fun playerCoverRequest(context: Context, url: String): ImageRequest.Builder =
    ImageRequest.Builder(context)
        .data(url)
        .size(PLAYER_ART_PX)
        .memoryCacheKeyExtra(PLAYER_ART_MEMORY_CACHE_KEY_EXTRA, PLAYER_ART_PX.toString())

/**
 * Loads the player's cover into [image]: the cover on screen stays until the next one is there (a skip never flashes the
 * placeholder), a failed load is tried [PlayerArtwork.ART_RETRIES] more times, and [onColors] gets each new cover's pixels, small
 * and square (with their side), for the page's frost and colours (an empty array when there is no cover).
 */
class PlayerArtLoader(private val image: ImageView, private val onColors: (pixels: IntArray, size: Int) -> Unit) {

    private val handler = Handler(Looper.getMainLooper())
    private var url: String? = null

    /** Another song's cover has just taken the place of the one on screen ([last]); [swiped]: a finger brought it in. */
    var onChanged: ((last: Drawable?, swiped: Boolean) -> Unit)? = null
    private var shown: MemoryCache.Key? = null
    private var retries = 0
    private var request: Disposable? = null
    private var tint: Disposable? = null

    fun load(url: String?) {
        if (url == this.url) return
        this.url = url
        retries = 0
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        tint?.dispose()
        if (url.isNullOrBlank()) {
            shown = null
            image.setImageDrawable(null)
            onColors(IntArray(0), 0)
            return
        }
        enqueue(url)
        loadColors(url)
    }

    /** [url]'s cover is in place already ([picture], from a swipe): it stays while the full one is found, and its colours are read. */
    fun adopt(url: String?, picture: Drawable?) {
        if (url == this.url) return
        if (url.isNullOrBlank() || picture == null) return load(url)
        this.url = url
        retries = 0
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        tint?.dispose()
        image.setImageDrawable(picture)
        onChanged?.invoke(null, true)
        enqueue(url, picture)
        loadColors(url)
    }

    private fun enqueue(url: String, inPlace: Drawable? = null) {
        val art = PlayerArtwork(url, image.context, shown)
        val last = image.drawable
        val request = (if (inPlace == null) art.request.newBuilder() else playerCoverRequest(image.context, url).placeholder(inPlace))
            .target(image)
            .listener(
                onSuccess = { _, result ->
                    if (url == this.url) {
                        shown = result.memoryCacheKey
                        if (inPlace == null && last != null) onChanged?.invoke(last, false)
                    }
                },
                onError = { _, _ ->
                    if (url != this.url) return@listener
                    if (retries < PlayerArtwork.ART_RETRIES) {
                        retries++
                        handler.postDelayed({ if (url == this.url) enqueue(url) }, PlayerArtwork.ART_RETRY_DELAY_MS)
                    } else {
                        // Gone for good: the music glyph, honestly, rather than the last song's cover.
                        shown = null
                        image.setImageDrawable(null)
                    }
                },
            )
            .build()
        this.request = SingletonImageLoader.get(image.context).enqueue(request)
    }

    /**
     * The cover's colours and frost from a medium software copy (the big one may live in graphics memory, where its pixels can't be
     * read): big enough that the blurred frost keeps the cover's shapes as soft blobs.
     */
    private fun loadColors(url: String) {
        val request = ImageRequest.Builder(image.context)
            .data(url)
            .size(TINT_PX)
            .allowHardware(false)
            .target(
                onSuccess = { result ->
                    if (url != this.url) return@target
                    val bitmap = result.toBitmap(TINT_PX, TINT_PX, Bitmap.Config.ARGB_8888)
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    onColors(pixels, bitmap.width)
                },
                onError = { if (url == this.url) onColors(IntArray(0), 0) },
            )
            .build()
        tint = SingletonImageLoader.get(image.context).enqueue(request)
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        tint?.dispose()
    }

    private companion object {
        const val TINT_PX = 96
    }
}
