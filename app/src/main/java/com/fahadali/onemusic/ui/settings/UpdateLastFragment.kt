package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.TextView
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.update.ReleaseNotes
import com.fahadali.onemusic.update.UpdateNotification
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Settings > App update > Last update (layout fragment_update_last): the version that is installed, since when, and what was new in it. */
class UpdateLastFragment : ReadingFragment(R.layout.fragment_update_last) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = view.context
        UpdateNotification.clear(ctx)
        view.findViewById<TextView>(R.id.last_name).text = getString(R.string.update_name, BuildConfig.VERSION_NAME)
        val looked = ctx.graph.device[DeviceKeys.UPDATE_LOOKED]
        view.findViewById<TextView>(R.id.last_when).text = listOfNotNull(
            getString(R.string.update_installed, whenSaid(ctx, installedAt(ctx))),
            if (looked > 0L) getString(R.string.update_checked, whenSaid(ctx, looked)) else null,
        ).joinToString("\n")
        view.findViewById<View>(R.id.last_retry).apply { Chips.asButton(this); setOnClickListener { load(view) } }
        load(view, savedInstanceState?.getInt(STATE_PLACE) ?: 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PLACE, view?.scrollY ?: 0)
    }

    /** [place]: how far down the page was before it was folded or unfolded. */
    private fun load(view: View, place: Int = 0) {
        val ctx = view.context
        val notes = view.findViewById<TextView>(R.id.last_notes)
        val busy = view.findViewById<View>(R.id.last_busy)
        val retry = view.findViewById<View>(R.id.last_retry)
        notes.isVisible = false
        retry.isVisible = false
        viewLifecycleOwner.lifecycleScope.launch {
            // Kept on the phone they are there at once: nothing turns for that.
            val waiting = launch { delay(BUSY_AFTER_MS); busy.isVisible = true }
            val said = ctx.graph.updates.installedNotes()
            waiting.cancel()
            busy.isVisible = false
            notes.isVisible = true
            retry.isVisible = said == null
            notes.text = when {
                said == null -> getString(R.string.update_last_unknown)
                said.isEmpty() -> getString(R.string.update_last_none)
                else -> ReleaseNotes.read(said, notes.paint.measureText("•  ").roundToInt(), ctx.getColor(R.color.update_dots))
            }
            if (place > 0) view.doOnNextLayout { it.scrollY = place }
        }
    }

    private fun whenSaid(context: Context, at: Long): String =
        DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

    private fun installedAt(context: Context): Long =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)

    private companion object {
        const val STATE_PLACE = "place"
        const val BUSY_AFTER_MS = 300L
    }
}
