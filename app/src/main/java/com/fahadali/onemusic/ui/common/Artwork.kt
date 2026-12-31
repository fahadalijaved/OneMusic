package com.fahadali.onemusic.ui.common

import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import coil3.load
import coil3.memory.MemoryCache
import coil3.request.crossfade
import coil3.request.SuccessResult
import com.fahadali.onemusic.R

/**
 * Song covers in rounded boxes: the box is clipped to its corners with a hairline over the picture (so a white cover still has an edge
 * on a white page), and shows a glyph on One UI 9.5's grey underneath while there is no picture.
 */
object Artwork {

    /** Fill, outline and corner clip of a cover box of [radiusPx] corners and an [outlinePx] edge. */
    fun styleBox(box: View, radiusPx: Float, outlinePx: Int) {
        val ctx = box.context
        box.background = GradientDrawable().apply {
            setColor(ctx.getColor(R.color.cover_empty))
            cornerRadius = radiusPx
        }
        box.foreground = GradientDrawable().apply {
            setColor(android.graphics.Color.TRANSPARENT)
            cornerRadius = radiusPx
            setStroke(outlinePx, ctx.getColor(R.color.cover_outline))
        }
        box.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
        box.clipToOutline = true
    }

    /** Fill, outline and clip of a round picture box (an artist's picture) with an [outlinePx] edge. */
    fun styleCircle(box: View, outlinePx: Int) {
        val ctx = box.context
        box.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ctx.getColor(R.color.cover_empty))
        }
        box.foreground = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(outlinePx, ctx.getColor(R.color.cover_outline))
        }
        box.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
        }
        box.clipToOutline = true
    }

    /**
     * Loads [uri] into [image] (nothing: the box's glyph shows). With [holdOver] the picture on screen stays until the new one is
     * there (the player's cover between songs) instead of the glyph flashing in between; it then fades in. [sizePx]: the picture is
     * decoded at that size (a list row's cover, known before the row is laid out); otherwise at the view's size.
     */
    fun load(image: ImageView, uri: String?, holdOver: Boolean = false, sizePx: Int = 0, heightPx: Int = sizePx) {
        if (uri.isNullOrBlank()) {
            image.setImageDrawable(null)
            image.setTag(KEY_TAG, null)
            return
        }
        val previous = image.getTag(KEY_TAG) as? MemoryCache.Key
        image.load(uri) {
            if (holdOver && previous != null) placeholderMemoryCacheKey(previous)
            // Decoded at the box's own size: a 16:9 still is not decoded square (wider than shown).
            if (sizePx > 0) size(sizePx, if (heightPx > 0) heightPx else sizePx)
            // There at once, as covers are everywhere in One UI 9.5's music app.
            crossfade(false)
            listener(
                onError = { _, _ -> image.setImageDrawable(null); image.setTag(KEY_TAG, null) },
                onSuccess = { _, result: SuccessResult -> image.setTag(KEY_TAG, result.memoryCacheKey) },
            )
        }
    }

    private val KEY_TAG = R.id.art_cache_key
}
