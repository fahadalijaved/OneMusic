package com.fahadali.onemusic.ui.oneui95

import android.animation.AnimatorInflater
import android.view.View
import androidx.annotation.AnimatorRes
import androidx.appcompat.R as AppCompatR

/**
 * How One UI's buttons, cards and rows give way under the finger: the library's own animators (a button to 96% of its size, a card to
 * 98%, a row to 99%, in 100 ms, and back in 350). Rows made from a layout name theirs there. It is the look only, run by the view's
 * pressed state: clicks, ripples and TalkBack stay as they are, and with the phone's animations off it is not there.
 */
object Press {

    fun button(vararg views: View) = views.forEach { it.gives(AppCompatR.animator.sesl_recoil_button_selector) }

    fun card(view: View) = view.gives(AppCompatR.animator.sesl_recoil_card_selector)

    fun row(view: View) = view.gives(AppCompatR.animator.sesl_recoil_list_selector)

    private fun View.gives(@AnimatorRes how: Int) {
        stateListAnimator = AnimatorInflater.loadStateListAnimator(context, how)
    }
}
