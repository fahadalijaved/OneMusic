package com.fahadali.onemusic.ui.oneui95

import android.view.View
import android.widget.CompoundButton
import android.widget.RadioButton
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat

/** A row that is one of a few choices, with a radio button at its start (Widget.OneMusic.RadioRow): the row takes the tap. */
object RadioRow {

    /** The whole row is one radio button to TalkBack; [button], in it, only shows whether it is the one. */
    fun of(row: View, button: CompoundButton) = ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = RadioButton::class.java.name
            info.isCheckable = true
            info.isChecked = button.isChecked
        }
    })
}
