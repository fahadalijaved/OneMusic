package com.fahadali.onemusic.ui.common

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.graphics.Point
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.view.WindowCallbackWrapper
import kotlin.math.roundToInt

/**
 * Where a finger last came down on one of the app's screens, so that a menu asked for with a long press opens there. A long press tells its
 * listener only which view was pressed. [follow] once, as the app starts.
 */
object LastTouch {

    private val at = Point()

    fun follow(app: Application) = app.registerActivityLifecycleCallbacks(Follower)

    /**
     * The place of the last touch in [view], from its top and its start edge; null when it did not lie on it (the menu was asked for with
     * TalkBack or a keyboard).
     */
    fun within(view: View): Point? {
        if (view.width == 0) return null
        val corner = IntArray(2).also(view::getLocationOnScreen)
        val x = at.x - corner[0]
        val y = at.y - corner[1]
        if (x !in 0..view.width || y !in 0..view.height) return null
        return Point(if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) view.width - x else x, y)
    }

    private object Follower : Application.ActivityLifecycleCallbacks {
        @SuppressLint("RestrictedApi")
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val window = activity.window ?: return
            val own = window.callback ?: return
            window.callback = object : WindowCallbackWrapper(own) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) at.set(event.rawX.roundToInt(), event.rawY.roundToInt())
                    return super.dispatchTouchEvent(event)
                }
            }
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
