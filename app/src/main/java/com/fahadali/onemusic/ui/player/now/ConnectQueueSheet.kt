package com.fahadali.onemusic.ui.player.now

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.oneui95.OneSheet
import com.fahadali.onemusic.ui.spotify.PlayerSources
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The receiver broadcasts the next ten songs. Editing remains with Spotify. */
class ConnectQueueSheet : OneSheet(R.layout.sheet_connect_queue) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val rows = view.findViewById<LinearLayout>(R.id.connect_queue_rows)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                PlayerSources.spotify.map { it?.upcoming }.distinctUntilChanged().collect { upcoming ->
                    if (upcoming == null) return@collect dismissAllowingStateLoss()
                    view.findViewById<View>(R.id.connect_queue_empty).isVisible = upcoming.isEmpty()
                    rows.removeAllViews()
                    for (track in upcoming) {
                        val row = layoutInflater.inflate(R.layout.item_queue_track, rows, false)
                        row.findViewById<TextView>(R.id.queue_title).text = track.title
                        row.findViewById<TextView>(R.id.queue_subtitle).text = track.artist
                        row.findViewById<View>(R.id.queue_more).isVisible = false
                        Artwork.load(row.findViewById(R.id.queue_art), track.cover)
                        rows.addView(row)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "connect_queue"
        fun show(activity: FragmentActivity) {
            val manager = activity.supportFragmentManager
            if (!manager.isStateSaved && manager.findFragmentByTag(TAG) == null) ConnectQueueSheet().show(manager, TAG)
        }
    }
}
