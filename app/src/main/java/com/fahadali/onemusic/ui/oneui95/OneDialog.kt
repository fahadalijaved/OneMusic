package com.fahadali.onemusic.ui.oneui95

import android.app.Dialog
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.TextViewCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.ThemeColors
import kotlin.math.roundToInt

/**
 * One UI's dialog as One UI 9.5 has it: its thick glass, a light along its edge, the lines of a message 21dp apart, and the back
 * gesture pulls it down a little before it closes (let go early, it springs back). Used in place of [AlertDialog.Builder] everywhere.
 */
class OneDialog(context: Context) : AlertDialog.Builder(context) {
    private var closable = true
    private var takesAway = false
    private var ownContent = false
    private var opener: View? = null

    /**
     * Asks before something is taken away: [question] and [what] follows from it are the message, without a title, and the button that does
     * it is red.
     */
    fun removes(question: CharSequence, what: CharSequence): OneDialog = apply {
        takesAway = true
        setMessage(context.getString(R.string.dialog_removes, question, what))
    }

    /** On a large screen the dialog stands by [view], the button or the bar it was opened from. */
    fun by(view: View?): OneDialog = apply { opener = view }

    override fun setCancelable(cancelable: Boolean): AlertDialog.Builder {
        closable = cancelable
        return super.setCancelable(cancelable)
    }

    override fun setView(view: View?): AlertDialog.Builder {
        ownContent = view != null
        return super.setView(view)
    }

    override fun setView(layoutResId: Int): AlertDialog.Builder {
        ownContent = true
        return super.setView(layoutResId)
    }

    override fun create(): AlertDialog = super.create().also { dialog ->
        // One with content of its own is plain, as the library leaves it.
        dress(dialog, glass = !ownContent, removes = takesAway)
        opener?.let { standBy(dialog, it) }
        if (closable) dialog.onBackPressedDispatcher.addCallback(dialog, BackPull(dialog))
    }

    private class BackPull(private val dialog: AlertDialog) : OnBackPressedCallback(true) {
        private val decor get() = dialog.window?.decorView

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            val view = decor ?: return
            view.animate().cancel()
            view.translationY = ThemeColors.dp(view.context, PULL_DP) * PULL.getInterpolation(backEvent.progress.coerceIn(0f, 1f))
        }

        override fun handleOnBackCancelled() {
            decor?.animate()?.translationY(0f)?.setDuration(RETURN_MS)?.setInterpolator(FastOutSlowInInterpolator())?.start()
        }

        override fun handleOnBackPressed() = dialog.cancel()
    }

    companion object {
        /** How far the gesture pulls the dialog down, and how it eases; the time back when it is given up. */
        private const val PULL_DP = 36f
        private val PULL = DecelerateInterpolator(1.5f)
        private const val RETURN_MS = 100L

        /** What a dialog is told it stands by: a bar along the top, or anything else. */
        private const val BY_VIEW = 0
        private const val BY_TOOLBAR = 1

        /**
         * What One UI 9.5 gives a dialog over the library's: the lines of its message, the light along its edge, its [glass] where it has any,
         * and red on the button of one that [removes]. For the library's own dialogs (its time wheels) too.
         */
        fun dress(dialog: AlertDialog, glass: Boolean, removes: Boolean = false) {
            val decor = dialog.window?.decorView ?: return
            // The dialog's panel is there once its window is.
            decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    val panel = v.findViewById<View>(androidx.appcompat.R.id.parentPanel) ?: return
                    v.findViewById<TextView>(android.R.id.message)?.let {
                        TextViewCompat.setLineHeight(it, v.resources.getDimensionPixelSize(R.dimen.dialog_message_line))
                    }
                    if (removes) dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(v.context.getColor(androidx.appcompat.R.color.sesl_functional_red_light))
                    keepWidth(dialog)
                    shapeButtons(dialog)
                    if (CanvasBlur.themed(v.context)) return
                    val radius = v.resources.getDimension(androidx.appcompat.R.dimen.sesl_dialog_background_corner_radius)
                    if (!glass || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
                    // The light goes with the glass, which the library has just given it: ours over that.
                    if (panel.foreground == null) panel.foreground = EdgeLight(v.context, radius)
                    CanvasBlur.applyToWindow(
                        panel,
                        if (CanvasBlur.night(v.context)) CanvasBlur.THICK_DARK else CanvasBlur.THICK_LIGHT,
                        v.context.getColor(androidx.appcompat.R.color.sesl_dialog_blur_background_color),
                        radius,
                    )
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }

        /** "Highlight buttons" in the phone's accessibility settings: the library looks for it in the wrong table, so its buttons never have it. */
        private fun shapeButtons(dialog: AlertDialog) {
            val on = runCatching { Settings.System.getInt(dialog.context.contentResolver, "show_button_background", 0) == 1 }.getOrDefault(false)
            if (!on) return
            for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) runCatching {
                val button = dialog.getButton(which) ?: return@runCatching
                TextView::class.java.getMethod("semSetButtonShapeEnabled", Boolean::class.javaPrimitiveType).invoke(button, true)
            }
        }

        /** On a large screen the library's width is the least a dialog has, and a long message drew it over the whole screen: it is the width. */
        private fun keepWidth(dialog: Dialog) {
            val res = dialog.context.resources
            val width = TypedValue()
            val wide = res.configuration.screenWidthDp > res.configuration.screenHeightDp
            res.getValue(
                if (wide) androidx.appcompat.R.dimen.sesl_dialog_min_width_major else androidx.appcompat.R.dimen.sesl_dialog_min_width_minor, width, true,
            )
            if (width.type != TypedValue.TYPE_DIMENSION) return
            val px = width.getDimension(res.displayMetrics).roundToInt()
            if (px < res.displayMetrics.widthPixels) dialog.window?.setLayout(px, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        /** Only One UI can do it. Anywhere else the dialog stays at the bottom, in the middle. */
        private fun standBy(dialog: Dialog, view: View) {
            if (view.resources.configuration.smallestScreenWidthDp < SubPages.LARGE_SCREEN_DP) return
            runCatching {
                Dialog::class.java.getMethod("semSetAnchor", View::class.java, Int::class.javaPrimitiveType)
                    .invoke(dialog, view, if (view is Toolbar) BY_TOOLBAR else BY_VIEW)
            }
        }
    }
}
