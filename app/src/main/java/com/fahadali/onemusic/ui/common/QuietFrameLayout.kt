package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout

/** A page that is on its way out: while [quiet] a touch goes to what is under it. */
class QuietFrameLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    var quiet = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = !quiet && super.dispatchTouchEvent(event)
}
