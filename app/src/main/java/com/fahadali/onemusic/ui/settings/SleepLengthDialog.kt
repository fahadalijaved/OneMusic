package com.fahadali.onemusic.ui.settings

import android.app.Dialog
import android.os.Bundle
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.os.bundleOf
import androidx.picker.app.SeslTimePickerDialog
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.oneui95.OneDialog

/** A sleep timer of your own length: One UI's hour and minute wheels, up to 23 hours 59. Its page hears the length ([Listener]). */
class SleepLengthDialog : AppCompatDialogFragment() {

    interface Listener {
        fun onSleepLength(minutes: Int)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val minutes = requireArguments().getInt(ARG_MINUTES)
        return SeslTimePickerDialog(
            requireContext(),
            { _, hour, minute -> (parentFragment as? Listener)?.onSleepLength(hour * 60 + minute) },
            minutes / 60,
            minutes % 60,
            true,
        ).also {
            it.setTitle(R.string.sleep_timer_custom)
            OneDialog.dress(it, glass = true)
        }
    }

    companion object {
        const val TAG = "sleep_length"
        private const val ARG_MINUTES = "minutes"

        fun of(minutes: Int) = SleepLengthDialog().apply { arguments = bundleOf(ARG_MINUTES to minutes) }
    }
}
