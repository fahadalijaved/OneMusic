package com.fahadali.onemusic.ui.common

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.reflect.DeviceInfo
import androidx.reflect.view.SeslHapticFeedbackConstantsReflector

/** The short tick One UI gives when a gesture the user made lands (a swipe that changes the song). Never for a change made by code. */
object Haptics {

    /** One UI's own tick on a Samsung phone; the platform's clock tick elsewhere. */
    @SuppressLint("RestrictedApi") // The One UI library has no other way to it.
    fun tick(view: View) {
        val oneUi = if (DeviceInfo.isOneUI()) SeslHapticFeedbackConstantsReflector.semGetVibrationIndex(ONE_UI_TICK) else -1
        if (oneUi >= 0 && view.performHapticFeedback(oneUi)) return
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** One UI's index for the light tick of a settled step. */
    private const val ONE_UI_TICK = 41
}
