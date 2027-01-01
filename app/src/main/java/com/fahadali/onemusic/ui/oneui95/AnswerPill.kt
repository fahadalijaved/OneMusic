package com.fahadali.onemusic.ui.oneui95

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.fahadali.onemusic.ui.common.pageBars
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.google.android.material.oneui.dividerbuttonlayout.DividerButtonLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.max

/**
 * The two answers of a page that changes something, "Cancel | Save", as One UI 9.5 has them: a floating pill of glass at the foot of the
 * page, in the middle, over what scrolls under it; sideways two words in the bar at the top. Edit song info, Set as and the
 * widgets' settings share it.
 *
 * [stage] holds the page's [scroll] and gets the pill over it; [scroll]'s end stays clear of the pill, the gesture bar and the keyboard.
 * [place] again when the screen is turned.
 */
@SuppressLint("RestrictedApi")
class AnswerPill(
    private val frame: ToolbarLayout,
    private val stage: FrameLayout,
    private val scroll: ViewGroup,
    @StringRes no: Int,
    @StringRes yes: Int,
    private val onNo: () -> Unit,
    private val onYes: () -> Unit,
) {
    private val context: Context = stage.context
    private val pill = DividerButtonLayout(context)
    private val words = listOf(R.id.answer_no to no, R.id.answer_yes to yes)
    private val gap = context.resources.getDimensionPixelSize(R.dimen.answer_pill_bottom)
    private var covered = 0

    /** Whether each answer can be given now. */
    var canSayNo = true
        set(value) { field = value; show() }
    var canSayYes = true
        set(value) { field = value; show() }

    init {
        for ((id, word) in words) pill.getMenu().add(Menu.NONE, id, Menu.NONE, word)
        pill.setOnMenuItemClickListener { item -> answer(item.itemId); true }
        pill.foreground = EdgeLight(context)
        stage.clipChildren = false
        stage.addView(
            pill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = gap },
        )
        // Kept showing what is behind it as the page moves.
        FloatingGlass(pill, Glass().apply { rearm() })
        scroll.clipToPadding = false
        ViewCompat.setOnApplyWindowInsetsListener(stage) { _, insets ->
            covered = max(insets.pageBars.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            stage.post { clear(); reveal() }
            insets
        }
        stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> stage.post(::clear) }
        stage.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private val focus = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> stage.post(::reveal) }
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnGlobalFocusChangeListener(focus)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnGlobalFocusChangeListener(focus)
        })
        place()
    }

    /** In the pill, or in the bar on a screen that lies on its side. */
    fun place() {
        val inBar = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        pill.isVisible = !inBar
        // After the library has set up its toolbar: it makes that the activity's action bar, which drops what was in its menu before then.
        frame.toolbar.post {
            val menu = frame.toolbar.menu
            for ((id, word) in words) {
                menu.removeItem(id)
                if (inBar) menu.add(Menu.NONE, id, Menu.CATEGORY_SECONDARY, word).apply {
                    setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                    setOnMenuItemClickListener { answer(id); true }
                }
            }
            show()
        }
        show()
        stage.post(::clear)
    }

    private fun answer(id: Int) = if (id == R.id.answer_yes) onYes() else onNo()

    private fun show() {
        for (menu in listOf(pill.getMenu(), frame.toolbar.menu)) {
            menu.findItem(R.id.answer_no)?.isEnabled = canSayNo
            menu.findItem(R.id.answer_yes)?.isEnabled = canSayYes
        }
    }

    /** The pill stands over whatever covers the foot of the stage, and the page's end can be scrolled clear of both. */
    private fun clear() {
        if (stage.height == 0) return
        val at = IntArray(2).also(stage::getLocationInWindow)
        val under = (at[1] + stage.height - (stage.rootView.height - covered)).coerceIn(0, stage.height)
        if (pill.translationY != -under.toFloat()) pill.translationY = -under.toFloat()
        val room = under + if (pill.isVisible) pill.height + 2 * gap else gap
        if (scroll.paddingBottom != room) scroll.updatePadding(bottom = room)
    }

    /** The field that is written in stands clear of the pill, not only of the keyboard. */
    private fun reveal() {
        if (!pill.isVisible) return
        val field = scroll.findFocus() as? EditText ?: return
        val foot = IntArray(2).also(field::getLocationInWindow)[1] + field.height
        val over = IntArray(2).also(pill::getLocationInWindow)[1] - gap
        if (foot > over) scroll.scrollBy(0, foot - over)
    }

    /** The pill's own frost, in the tone of every floating bar here; without blur it keeps the library's plain ground. */
    private inner class Glass : FloatingGlass.Glass {
        override var blurred = false
            private set
        private var setUpAtNight = false

        override val current: Boolean
            get() = blurred == CanvasBlur.available(context) && (!blurred || setUpAtNight == CanvasBlur.night(context))

        override fun redraw() {
            if (blurred) pill.invalidate()
        }

        override fun rearm(): Boolean {
            val night = CanvasBlur.night(context)
            blurred = runCatching {
                pill.clearBlurInfo(context)
                pill.applyBlurInfo((if (night) FloatingGlass.PILL_DARK else FloatingGlass.PILL_LIGHT).curve)
            }.getOrDefault(false)
            setUpAtNight = night
            return blurred
        }
    }
}
