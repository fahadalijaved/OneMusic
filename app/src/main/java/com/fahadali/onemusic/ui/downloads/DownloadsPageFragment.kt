package com.fahadali.onemusic.ui.downloads

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.fragment.app.commit
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.runToEdges
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.shell.openPage

/**
 * The Downloads page as a page of its own (the main screen's More, a download's notification, Settings > Downloads, a snackbar's
 * View): "Downloads" with "86 songs · 1.4 GB" under it, and the page ([DownloadsFragment]); its selection has the main screen's floating
 * actions.
 */
class DownloadsPageFragment : OpenedPage(PageAddress.Kind.DOWNLOADS), DownloadsFragment.Host {

    override val layout: Int get() = R.layout.activity_downloads

    private val page: DownloadsFragment?
        get() = childFragmentManager.findFragmentById(R.id.downloads_container) as? DownloadsFragment

    private var summary: String? = null

    override fun onPage(view: View, saved: Bundle?) {
        summary = null
        frame.runToEdges()
        val title = getString(R.string.downloads_title)
        frame.setTitle(title)
        callIt(title)
        selectWith { }
        if (page == null) {
            childFragmentManager.commit {
                // It comes with its page, not after it.
                setCustomAnimations(R.anim.none, R.anim.none)
                replace(R.id.downloads_container, DownloadsFragment())
            }
        }
    }

    override fun playAll() {
        page?.playAll()
    }

    // What the list is shown in ([DownloadsFragment.Host]).

    override var bottomRoom: Int = 0
        private set

    override fun onBottomRoom(room: Int) {
        bottomRoom = room
        page?.setBottomRoom(room)
    }

    /** The list runs up under the bar, as on every opened page. */
    override fun onListMade(list: RecyclerView) {
        if (chrome.floatingBar == null) chrome.floatBar(list) { page?.setTopRoom(it) }
    }

    override fun onSummary(summary: String?) {
        if (summary == this.summary) return
        this.summary = summary
        frame.setSubtitle(summary)
    }

    override fun onPlayable(playable: Boolean) {
        this.playable = playable
    }

    companion object {
        fun page() = PageAddress(PageAddress.Kind.DOWNLOADS)

        /** Opens the Downloads page. */
        fun open(activity: Activity) = activity.openPage(page())

        /** Android's storage page (to free up space); App info's when a phone has none. */
        fun openStorageSettings(activity: Activity) {
            try {
                activity.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Permissions.openAppSettings(activity)
            }
        }
    }
}
