package com.fahadali.onemusic.ui.common

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle

/**
 * A page opened from the main screen ([SubPages.open]): edge to edge, system bar icons for light or dark, and, when the phone is folded
 * or unfolded while it is open, reopened in the other form (pop-over or full screen). Declared in the manifest with
 * configChanges="screenSize|smallestScreenSize|screenLayout|orientation", so a fold does not recreate it first.
 */
abstract class SubPageActivity : AppCompatActivity() {

    private var reopening = false

    /** Another app, or Android, has been asked something and will answer this page. */
    private var asked = false

    /** The first page of a window: a touch beside it or Back closes it, and it has no arrow, as in Samsung's apps. */
    protected val opensWindow: Boolean
        get() = intent.getBooleanExtra(SubPages.EXTRA_POP_OVER, false) && intent.getBooleanExtra(SubPages.EXTRA_FIRST, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open += this
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        applySystemBarAppearance()
    }

    override fun onStart() {
        super.onStart()
        // One under another page is only made once it can be seen, and the phone may have been folded since it was asked for.
        reopenInOtherForm()
    }

    override fun onDestroy() {
        open -= this
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        reopenInOtherForm()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) reopenInOtherForm()
    }

    /** A permission is about to be asked for: its answer goes to this page, which stays until then. (Other questions are seen to here.) */
    fun awaitAnswer() {
        asked = true
    }

    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (requestCode >= 0) asked = true
        try {
            super.startActivityForResult(intent, requestCode, options)
        } catch (error: ActivityNotFoundException) {
            asked = false
            throw error
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        answered()
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        answered()
    }

    private fun answered() {
        asked = false
        reopenInOtherForm()
    }

    /** A dialog or a menu of this page is up, and would go with it. (Under another page there is no such thing: that one is in front.) */
    private val covered: Boolean get() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !hasWindowFocus()

    private val stays: Boolean get() = asked || covered || !canReopen

    /**
     * Whether the page can be opened anew now. One that is in the middle of something says no, and calls [reopenInOtherForm] once that is
     * done.
     */
    protected open val canReopen: Boolean get() = true

    /** Just before the page is opened in its other form and this one closes. */
    protected open fun onReopen() = Unit

    /**
     * Opens the page in its other form if the phone was folded or unfolded since it was opened, and with it those that lie under and over
     * it: the lowest first, so that each comes to lie where it was. The one in front decides when.
     */
    fun reopenInOtherForm() {
        val pages = pagesHere()
        val front = pages.lastOrNull() ?: return
        if (front.reopening || front.stays || pages.none(front::unlikeScreen)) return
        front.reopening = true
        front.window.decorView.post {
            front.reopening = false
            if (!front.isFinishing && !front.isDestroyed && !front.stays) front.reopenAll()
        }
    }

    private fun reopenAll() {
        // One in the middle of something stays, and those under it with it: they would come to lie over it. They follow when they are in front.
        val free = pagesHere().let { pages -> pages.drop(pages.indexOfLast { it.asked || !it.canReopen } + 1) }
        for (page in free.dropWhile { !unlikeScreen(it) }) {
            page.onReopen()
            SubPages.openAgain(page, from = this)
            page.finish()
        }
    }

    /** Whether [page] has the form of the screen it was opened on. Asked of the one in front: Android tells one that can't be seen of no change. */
    private fun unlikeScreen(page: SubPageActivity) = SubPages.wantsPopOver(this) != page.intent.getBooleanExtra(SubPages.EXTRA_POP_OVER, false)

    /** The open pages of this one's task, the lowest first. */
    private fun pagesHere() = open.filter { it.taskId == taskId && !it.isFinishing && !it.isDestroyed }.sortedBy { SubPages.depthOf(it.intent) }

    private fun applySystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private companion object {
        val open = mutableListOf<SubPageActivity>()
    }
}
