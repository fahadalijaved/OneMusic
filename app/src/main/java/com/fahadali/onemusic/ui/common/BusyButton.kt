package com.fahadali.onemusic.ui.common

import android.view.View
import android.widget.Button
import androidx.core.view.ViewCompat

/**
 * A pill button that can wait: [busy] keeps the button's size and place, takes its label away, shows the circular spinner over it in
 * the label's colour and tells TalkBack what it is waiting for ([busyLabel]). Not busy: the label is back and the spinner gone.
 */
class BusyButton(private val button: Button, private val spinner: View) {

    private var label: CharSequence = button.text

    init {
        spinner.isClickable = false
        spinner.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        (spinner as? android.widget.ProgressBar)?.indeterminateTintList = button.textColors
    }

    var busy: Boolean = false
        private set

    /** The label while not busy. */
    fun setText(text: CharSequence) {
        label = text
        if (!busy) button.text = text
    }

    fun setBusy(busy: Boolean, busyLabel: CharSequence) {
        this.busy = busy
        button.text = if (busy) "" else label
        button.isActivated = busy
        spinner.visibility = if (busy) View.VISIBLE else View.GONE
        button.contentDescription = if (busy) busyLabel else null
        ViewCompat.setStateDescription(button, if (busy) busyLabel else null)
    }
}
