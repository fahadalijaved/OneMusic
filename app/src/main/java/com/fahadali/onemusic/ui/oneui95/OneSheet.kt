package com.fahadali.onemusic.ui.oneui95

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.annotation.LayoutRes
import androidx.core.view.WindowCompat
import androidx.core.view.updateLayoutParams
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.CanvasBlur
import dev.oneuiproject.oneui.app.SemBottomSheetDialogFragment

/**
 * One UI's bottom sheet as One UI 9.5 has it: a plain ground with round corners (ThemeOverlay.OneMusic.Sheet), a short handle at its
 * top, and the phone's status bar stays while it is open. Used in place of the design library's everywhere.
 */
open class OneSheet(@LayoutRes layout: Int) : SemBottomSheetDialogFragment(layout) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val sheet = view.parent as? FrameLayout ?: return
        // The library's own glass, taken off: the ground is plain.
        CanvasBlur.clear(sheet)
        sheet.outlineProvider = ViewOutlineProvider.BACKGROUND
        sheet.clipToOutline = true
        val res = view.resources
        view.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = res.getDimensionPixelSize(R.dimen.sheet_top_room) }
        val handle = View(view.context).apply {
            setBackgroundResource(R.drawable.sheet_handle)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        sheet.addView(
            handle,
            FrameLayout.LayoutParams(res.getDimensionPixelSize(R.dimen.sheet_handle_width), res.getDimensionPixelSize(R.dimen.sheet_handle_height)).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = res.getDimensionPixelSize(R.dimen.sheet_handle_top)
            },
        )
    }

    override fun onStart() {
        super.onStart()
        // The library's sheet hides the status bar as it starts. It stays here, with the icons the page under the sheet gave it.
        val window = dialog?.window ?: return
        val page = requireActivity().window
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val under = WindowCompat.getInsetsController(page, page.decorView)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = under.isAppearanceLightStatusBars
            isAppearanceLightNavigationBars = under.isAppearanceLightNavigationBars
        }
    }
}
