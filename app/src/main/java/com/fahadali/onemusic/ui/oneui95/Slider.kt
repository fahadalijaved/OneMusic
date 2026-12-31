package com.fahadali.onemusic.ui.oneui95

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.appcompat.widget.SeslSeekBar
import com.fahadali.onemusic.ui.common.Haptics
import kotlin.math.abs

/**
 * One UI's slider as One UI 9.5 has it: a finger takes hold of it only once it has moved as far as anywhere else on the phone (the library's
 * gives way sooner, and a slip changed the value), and it ticks as the finger reaches its lowest or highest value.
 */
@SuppressLint("RestrictedApi", "PrivateResource")
open class Slider @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle) :
    SeslSeekBar(context, attrs, defStyleAttr) {

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var held = false
    private var said = -1

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                held = false
                said = progress
            }
            MotionEvent.ACTION_MOVE -> if (!held) {
                if (isEnabled && abs(event.x - downX) <= slop) return true
                held = true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onProgressRefresh(scale: Float, fromUser: Boolean, progress: Int) {
        super.onProgressRefresh(scale, fromUser, progress)
        // Asked for while the view is still being made, before its own fields are.
        if (!fromUser || !held) return
        if (progress != said && (progress == min || progress == max)) Haptics.tick(this)
        said = progress
    }
}
