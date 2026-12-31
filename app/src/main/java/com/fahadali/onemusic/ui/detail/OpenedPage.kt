package com.fahadali.onemusic.ui.detail

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import androidx.annotation.LayoutRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.SeslFragmentTransactionAnimationSet
import androidx.fragment.app.SeslFragmentTransitionHelper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.PageFrameLayout
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.onFlatPage
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.library.SelectionTop
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.OpenedPages
import com.google.android.material.appbar.AppBarLayout
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.launch

/**
 * A page opened over the main screen's tabs ([PageAddress] says which): a frame with a bar of its own, and what is in it. The mini player,
 * the player's sheet, the floating actions and the side menu are the main screen's and stand still ([OpenedPages], [pages]).
 *
 * A page under others keeps its view while it is one of the last few; further down only its place is kept ([save]), and its view is made
 * again from that ([onPage]), as after a fold or once the process was gone. What belongs to the view ([ofView]) goes with it.
 */
abstract class OpenedPage(private val kind: PageAddress.Kind) : Fragment() {

    // Before everything that is of the view.
    private val parts = ArrayList<OfView<*>>()

    val address: PageAddress get() = PageAddress(kind, requireArguments())

    @get:LayoutRes
    protected abstract val layout: Int

    /** The main screen's part for its pages. */
    protected val pages: OpenedPages get() = (requireActivity() as MainActivity).pages

    var frame: PageFrameLayout by ofView()
        private set
    var chrome: PageChrome by ofView()
        private set

    /** The page selects with the main screen's floating actions; null while it has no view, or if it never selects. */
    var selectionBar: SelectionBar? = null
        private set

    /** The page has songs the idle mini player's Play would play ([playAll]). */
    var playable = false
        protected set(value) {
            if (field == value) return
            field = value
            if (view != null) pages.onPlayable()
        }

    open fun playAll() = Unit

    /** The page has its view, and all of it is in place. */
    private var made = false

    /** The page's bar searches it. */
    val searching: Boolean get() = made && frame.isSearchMode

    /** The bar that moves as the page is scrolled; null while the page has no view. */
    val bar: AppBarLayout? get() = if (made) frame.appBarLayout else null

    /** The glass at the page's top. */
    val glass: List<FloatingGlass> get() = if (made) listOfNotNull(chrome.floatingBar?.glass, SelectionTop.of(frame)?.glass) else emptyList()

    /** Songs are being picked on the page. */
    val selecting: Boolean get() = selectionBar?.active == true

    /** Something on the page takes Back before the page itself goes. */
    open val holdsBack: Boolean get() = selecting

    /** Back, while the page [holdsBack]. */
    open fun onBack() {
        selectionBar?.end()
    }

    /** The page's view is there; [saved]: what [save] kept of the last one. */
    protected abstract fun onPage(view: View, saved: Bundle?)

    /** What the page's views do not keep by themselves. */
    protected open fun save(out: Bundle) = Unit

    /** The room the main screen's floating bar takes at the page's foot. */
    protected open fun onBottomRoom(room: Int) = Unit

    /** Another page comes over this one, or this one goes: nothing on it may go on taking Back, which the library's bar does while it searches. */
    protected open fun onCovered() {
        selectionBar?.end()
    }

    /** The page over this one has gone. */
    protected open fun onUncovered() = Unit

    private var kept: Bundle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kept = savedInstanceState?.getBundle(KEY_KEPT)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(layout, container, false)

    // A touch that nothing on the page wants is not for the tabs under it either. No click: TalkBack would read the whole page as a button.
    @SuppressLint("ClickableViewAccessibility")
    final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // The page's own colours stay, and those of the screen behind it.
        seslSetPredictiveBackEnabled(OpenedPages.FOLLOWS_FINGER && ValueAnimator.areAnimatorsEnabled(), true)
        // The library makes a new frame's toolbar the screen's action bar, which then writes its menu for it and holds on to it.
        (requireActivity() as AppCompatActivity).setSupportActionBar(null)
        pages.onFrameMade()
        seslSetOnTransitionCallback(comingBack)
        frame = (view as PageFrameLayout).apply {
            inside = true
            setBackgroundColor(ThemeColors.page(context))
            setOnTouchListener { _, _ -> true }
            appBarLayout.setUseFloatingToolbar(false)
            onFlatPage()
        }
        chrome = PageChrome(frame, pages.miniPlayer)
        onPage(view, kept)
        made = true
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                pages.bottomRoom.collect { room ->
                    chrome.setBottomRoom()
                    onBottomRoom(room)
                }
            }
        }
    }

    /** The page's selection: the main screen's floating actions under a bar of the page's own. [then]: it begins or ends. */
    protected fun selectWith(then: (Boolean) -> Unit): SelectionBar =
        SelectionBar(frame, pages.editBar, pages.miniPlayer) { on ->
            then(on)
            pages.onSelecting(on)
        }.also { selectionBar = it }

    /** The name the page is announced by as it comes. */
    protected fun callIt(name: CharSequence) {
        if (name.isNotEmpty()) ViewCompat.setAccessibilityPaneTitle(frame, name)
    }

    /** [setUp] the bar's items once the library is through with its toolbar: those added before that do not show. */
    protected fun onceBarIsSetUp(setUp: () -> Unit) {
        frame.toolbar.post { if (view != null) setUp() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (view != null) kept = Bundle().also(::save)
        outState.putBundle(KEY_KEPT, kept)
    }

    /**
     * Back with the finger: let go early, the library takes the page the rest of the way but leaves it as faint as the finger had brought it.
     */
    private val comingBack = object : SeslOnTransitionCallback {
        private var held = false

        override fun onTransitionStarted(info: SeslOnTransitionCallback.TransitionInfo) {
            held = false
        }

        override fun onTransitionProgressed(info: SeslOnTransitionCallback.TransitionInfo) {
            held = true
        }

        @SuppressLint("RestrictedApi") // One UI's own time for it.
        override fun onTransitionCommitted(info: SeslOnTransitionCallback.TransitionInfo) {
            if (held && info.isEnter && info.isPop) view?.animate()?.alpha(1f)?.setDuration(SeslFragmentTransitionHelper.getAlphaDuration().toLong())?.start()
            held = false
        }

        override fun onTransitionCancelled(info: SeslOnTransitionCallback.TransitionInfo) {
            held = false
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        val view = view ?: return
        // It went off to the side and out of sight as it was covered; where nothing moves, nothing brings it back.
        if (!hidden && pages.still) {
            view.translationX = 0f
            view.alpha = 1f
        }
        if (hidden) onCovered() else onUncovered()
    }

    override fun onResume() {
        super.onResume()
        pages.onSettled()
    }

    override fun onStop() {
        super.onStop()
        // Closed: while its view is still in the window, for that is where the library's bar takes itself off Back.
        if (isRemoving && view != null) onCovered()
    }

    override fun onDestroyView() {
        kept = Bundle().also(::save)
        super.onDestroyView()
        made = false
        selectionBar = null
        parts.forEach { it.value = null }
    }

    /** The page that comes in and goes out again lies over the other, whichever of the two was put in first. */
    override fun onCreateAnimation(transit: Int, enter: Boolean, nextAnim: Int): Animation? {
        val library = super.onCreateAnimation(transit, enter, nextAnim)
        val still = (activity as? MainActivity)?.pages?.still != false
        val over = !still && (SeslFragmentTransactionAnimationSet.isOpenEnter(nextAnim) || SeslFragmentTransactionAnimationSet.isPopExit(nextAnim))
        view?.translationZ = if (over) 1f else 0f
        return if (still) AlphaAnimation(1f, 1f).apply { duration = 0 } else library
    }

    /** Something of the page's view: gone with it, so that a page further down the stack holds on to nothing. */
    protected fun <T : Any> ofView(): ReadWriteProperty<OpenedPage, T> = OfView<T>().also(parts::add)

    private class OfView<T : Any> : ReadWriteProperty<OpenedPage, T> {
        var value: T? = null
        override fun getValue(thisRef: OpenedPage, property: KProperty<*>): T = checkNotNull(value) { "${property.name}: the page has no view" }

        override fun setValue(thisRef: OpenedPage, property: KProperty<*>, value: T) {
            this.value = value
        }
    }

    private companion object {
        const val KEY_KEPT = "page:kept"
    }
}
