package com.fahadali.onemusic.ui.account

import android.widget.ImageView
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.R as OuiR

/**
 * An account's or a channel's picture in a circle: loaded by Coil off the main thread, with One UI's contact glyph on the inset
 * colour while there is none (signed in without a picture, offline).
 */
object AccountAvatar {

    fun show(image: ImageView, url: String?) {
        Artwork.styleCircle(image, image.resources.getDimensionPixelSize(R.dimen.art_outline))
        val glyph = image.context.getDrawable(OuiR.drawable.ic_oui_contact_outline)?.mutate()?.apply {
            setTint(ThemeColors.textSecondary(image.context))
        }
        if (url.isNullOrBlank()) {
            // A recycled view may still be loading another picture.
            image.dispose()
            image.scaleType = ImageView.ScaleType.CENTER_INSIDE
            val inset = (image.layoutParams?.width ?: 0) / 5
            image.setPadding(inset, inset, inset, inset)
            image.setImageDrawable(glyph)
            return
        }
        image.setPadding(0, 0, 0, 0)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        // The address comes with a small size in it; the picture is asked for as large as it is shown.
        val shown = image.layoutParams?.width ?: 0
        image.load(if (shown > 0) url.artworkAt(shown) else url) {
            crossfade(false)
            error(glyph)
        }
    }
}
