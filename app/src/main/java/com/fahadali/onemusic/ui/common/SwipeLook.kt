package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.SeslSwipeListAnimator
import com.fahadali.onemusic.R

/** What shows under a row as it is swiped, as in One UI's call list: the action's colour, and on it its picture and its name in white. */
object SwipeLook {

    class Side(val text: String, @param:ColorInt val colour: Int, @param:DrawableRes val icon: Int)

    fun of(context: Context, leftToRight: Side, rightToLeft: Side): SeslSwipeListAnimator.SwipeConfiguration {
        val res = context.resources
        return SeslSwipeListAnimator.SwipeConfiguration().apply {
            textLeftToRight = leftToRight.text
            colorLeftToRight = leftToRight.colour
            drawableLeftToRight = icon(context, leftToRight.icon)
            textRightToLeft = rightToLeft.text
            colorRightToLeft = rightToLeft.colour
            drawableRightToLeft = icon(context, rightToLeft.icon)
            drawablePadding = res.getDimensionPixelOffset(R.dimen.swipe_padding)
            // It is taken in dp there, so the phone's text size goes in here.
            textSize = (res.getDimension(R.dimen.swipe_text_size) / res.displayMetrics.density).toInt()
            textColor = context.getColor(R.color.swipe_text)
        }
    }

    /** The animator draws a picture as large as its bounds are: one without any can't be seen. */
    private fun icon(context: Context, @DrawableRes id: Int): Drawable = requireNotNull(ContextCompat.getDrawable(context, id)).mutate().apply {
        setTint(context.getColor(R.color.swipe_text))
        setBounds(0, 0, intrinsicWidth, intrinsicHeight)
    }
}
