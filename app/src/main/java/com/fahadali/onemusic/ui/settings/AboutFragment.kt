package com.fahadali.onemusic.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.MenuItemCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.update.UpdateCenter
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.design.R as DesignR
import kotlinx.coroutines.launch

/**
 * About OneMusic (layout fragment_about), as One UI 9.5's music app lays its own out: the name and the version near the top, and at the
 * foot three grey buttons, the licence, the open-source licences and the credits. In a wide, low window the two stand side by side. The
 * bar has no name, and a button for Android's own page about the app.
 *
 * Under the version stands whether there is a newer one ([UpdateCenter]), looked for as the page opens, and Update, which opens its page.
 */
class AboutFragment : Fragment(R.layout.fragment_about) {

    private lateinit var page: LinearLayout
    private lateinit var words: View
    private lateinit var buttons: View

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        page = view.findViewById(R.id.about_page)
        words = view.findViewById(R.id.about_words)
        buttons = view.findViewById(R.id.about_buttons)
        view.findViewById<TextView>(R.id.about_version).text = getString(R.string.about_version, versionName(ctx))
        view.findViewById<Button>(R.id.about_licence).setOnClickListener {
            openLicence(getString(R.string.about_licence_name), OpenSourceLibraries.GPL_TEXT)
        }
        view.findViewById<Button>(R.id.about_open_source).setOnClickListener { open(SettingsActivity.Page.LICENCES) }
        view.findViewById<Button>(R.id.about_credits).setOnClickListener { open(SettingsActivity.Page.CREDITS) }
        followUpdates(view, first = savedInstanceState == null)
        activity?.findViewById<ToolbarLayout>(R.id.settings_frame)?.let(::dressBar)
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        place()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (view != null) place()
    }

    private fun followUpdates(view: View, first: Boolean) {
        val updates = requireContext().graph.updates
        val line = view.findViewById<TextView>(R.id.about_update)
        val quiet = line.currentTextColor
        val button = view.findViewById<Button>(R.id.about_update_button)
        // Also when the app was ended behind this page: what was known of a newer version went with it.
        if (first && updates.state.value !is UpdateCenter.State.Newer || updates.state.value == UpdateCenter.State.Idle) updates.look()
        button.setOnClickListener { if (updates.state.value is UpdateCenter.State.Newer) open(SettingsActivity.Page.UPDATE) else updates.look() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                updates.state.collect { state ->
                    line.text = when (state) {
                        UpdateCenter.State.Idle -> null
                        UpdateCenter.State.Looking -> getString(R.string.update_looking)
                        UpdateCenter.State.Newest -> getString(R.string.update_newest)
                        UpdateCenter.State.Unknown -> getString(R.string.update_unknown)
                        is UpdateCenter.State.Newer -> getString(R.string.update_available, state.update.version)
                    }
                    line.setTextColor(if (state is UpdateCenter.State.Newer) ThemeColors.textPrimary(line.context) else quiet)
                    button.isVisible = state is UpdateCenter.State.Newer || state is UpdateCenter.State.Unknown
                    button.setText(if (state is UpdateCenter.State.Newer) R.string.update_update else R.string.update_retry)
                }
            }
        }
    }

    private fun open(to: SettingsActivity.Page) = SettingsActivity.open(requireActivity(), to)

    private fun dressBar(frame: ToolbarLayout) {
        frame.isExpandable = false
        frame.setTitle(null)
        // The page still has its name for TalkBack.
        requireActivity().title = getString(R.string.settings_about)
        // After the library has set up its toolbar: that drops what was in the menu before.
        frame.toolbar.post {
            if (view == null || frame.toolbar.menu.findItem(R.id.menu_app_info) != null) return@post
            val info = frame.toolbar.menu.add(Menu.NONE, R.id.menu_app_info, Menu.NONE, R.string.about_app_info)
            info.setIcon(DesignR.drawable.oui_des_ic_ab_app_info)
            // The picture itself is black, also at night.
            MenuItemCompat.setIconTintList(info, ColorStateList.valueOf(ThemeColors.textPrimary(requireContext())))
            info.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        frame.toolbar.setOnMenuItemClickListener {
            val app = Uri.fromParts("package", requireContext().packageName, null)
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
            } catch (_: ActivityNotFoundException) {
                // A phone without that page: nothing to open.
            }
            true
        }
    }

    /** The shares of the window's height and width that One UI gives the parts of this page. */
    private fun place() {
        val now = resources.configuration
        val density = resources.displayMetrics.density
        val height = now.screenHeightDp * density
        val upright = now.screenHeightDp >= now.screenWidthDp
        page.orientation = if (upright) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val end = if (upright) (height * END_SHARE).roundToInt() else 0
        page.updatePadding(top = end, bottom = end)
        // All the room left over goes between them, and never less than its share.
        page.findViewById<View>(R.id.about_between).isVisible = upright
        for (half in listOf(words, buttons)) {
            half.updateLayoutParams<LinearLayout.LayoutParams> {
                width = if (upright) ViewGroup.LayoutParams.MATCH_PARENT else 0
                this.height = if (upright) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
                weight = if (upright) 0f else 1f
                topMargin = if (upright && half === buttons) (height * BETWEEN_SHARE).roundToInt() else 0
            }
            // Side by side, each stands a little over its middle.
            half.findViewWithTag<View>(OVER).isVisible = !upright
            half.findViewWithTag<View>(UNDER).isVisible = !upright
        }
        page.weightSum = if (upright) 1f else 2f
        val column = if (upright) now.screenWidthDp else now.screenWidthDp / 2
        val low = now.screenWidthDp in WIDE_FROM_DP until WIDE_TO_DP && now.screenHeightDp <= LOW_DP
        val wide = if (now.screenWidthDp < NARROW_DP || low) BUTTON_DP else column * BUTTON_SHARE
        for (id in listOf(R.id.about_licence, R.id.about_open_source, R.id.about_credits)) {
            page.findViewById<View>(id).updateLayoutParams { width = (wide * density).roundToInt() }
        }
    }

    private fun versionName(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    private companion object {
        /** Over the name and under the buttons, and the least between them, of the window's height. */
        const val END_SHARE = 0.05f
        const val BETWEEN_SHARE = 0.07f

        /** The buttons' width: a share of the page, or as it is in a narrow or a low window. */
        const val BUTTON_SHARE = 0.6f
        const val BUTTON_DP = 240f
        const val NARROW_DP = 480
        const val WIDE_FROM_DP = 589
        const val WIDE_TO_DP = 960
        const val LOW_DP = 411

        const val OVER = "over"
        const val UNDER = "under"
    }
}
