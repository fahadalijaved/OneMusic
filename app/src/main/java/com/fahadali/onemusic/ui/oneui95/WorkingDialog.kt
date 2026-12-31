package com.fahadali.onemusic.ui.oneui95

import android.content.Context
import android.view.LayoutInflater
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.fahadali.onemusic.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One UI's dialog with a ring and a word ([text]) while something is under way that has to end first; a moment's work never shows it. */
class WorkingDialog(private val context: Context, private val scope: CoroutineScope, @StringRes private val text: Int) {

    private var dialog: AlertDialog? = null
    private var waiting: Job? = null

    fun show(on: Boolean) {
        waiting?.cancel()
        if (!on) {
            dialog?.dismiss()
            dialog = null
            return
        }
        if (dialog != null) return
        waiting = scope.launch {
            delay(AFTER_MS)
            val content = LayoutInflater.from(context).inflate(R.layout.dialog_working, null)
            content.findViewById<TextView>(R.id.working_text).setText(text)
            dialog = OneDialog(context).setView(content).setCancelable(false).show()
        }
    }

    private companion object {
        const val AFTER_MS = 300L
    }
}
