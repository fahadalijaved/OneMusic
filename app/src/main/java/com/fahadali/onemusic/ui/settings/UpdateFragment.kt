package com.fahadali.onemusic.ui.settings

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SeslProgressBar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.update.AppUpdates
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.BusyButton
import com.fahadali.onemusic.ui.common.BusySpinner
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.onFlatPage
import com.fahadali.onemusic.ui.common.seeThroughBar
import com.fahadali.onemusic.ui.common.waitWith
import com.fahadali.onemusic.ui.downloads.Sizes
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.update.ReleaseNotes
import com.fahadali.onemusic.update.UpdateCenter
import com.fahadali.onemusic.update.UpdateCenter.State
import com.fahadali.onemusic.update.UpdateInstall
import com.fahadali.onemusic.update.UpdateNotification
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > App update (layout fragment_update), as a phone's software update looks in One UI 9.5. Quiet, it is the app's name and version
 * over a soft light, and the button that looks for a newer one; how it goes about that by itself is in the bar's menu. A newer version has
 * a picture over it, its name, what is new in it and its size; Download shows how far it is and can be cancelled; then Install now hands it
 * to Android. Later leaves it as it is. What it does goes on without the page ([UpdateCenter]).
 */
class UpdateFragment : Fragment(R.layout.fragment_update) {

    private val updates: UpdateCenter get() = requireContext().graph.updates
    private lateinit var yes: BusyButton

    /** Android ended the app while its page for the permission was open: the installation goes on once the update is found again. */
    private var installWhenReady = false

    /** It was looked for while this page was there: only then does it say what came of it. */
    private var looked = false

    /** When it began to look: an answer that comes at once waits until the eye has seen the question. */
    private var lookingSince = 0L

    /** The dots after a heading, while something is under way. */
    private var dots: Job? = null

    /** The page's ground, a newer version's picture on it. */
    private var ground: PictureGround? = null

    /** The system's bar under the page. */
    private var navigation = 0

    /** What the page shows now; null before the first. */
    private var shown: State? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        installWhenReady = savedInstanceState?.getBoolean(STATE_INSTALL) == true
        looked = savedInstanceState?.getBoolean(STATE_LOOKED) == true
        activity?.findViewById<ToolbarLayout>(R.id.settings_frame)?.let(::dressBar)
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            navigation = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            place(view)
            insets
        }
        view.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) v.post { this.view?.let { place(it); placePicture(it) } }
        }
        yes = BusyButton(view.findViewById(R.id.update_yes), view.findViewById(R.id.update_yes_busy))
        view.findViewById<BusySpinner>(R.id.update_yes_busy).tint(view.findViewById<Button>(R.id.update_yes).currentTextColor)
        view.findViewById<TextView>(R.id.update_name).text = getString(R.string.update_name, BuildConfig.VERSION_NAME)
        view.findViewById<View>(R.id.update_panel).run {
            background = UpdatePicture(context)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, ThemeColors.dp(view.context, PANEL_CORNERS_DP))
            }
            clipToOutline = true
        }
        view.findViewById<NestedScrollView>(R.id.update_scroll).setOnScrollChangeListener { _, _, y, _, _ -> ground?.up = y }
        view.findViewById<Button>(R.id.update_no).setOnClickListener { if (updates.state.value is State.Fetching) updates.cancel() else leave() }
        view.findViewById<Button>(R.id.update_yes).setOnClickListener { goOn() }
        // Told of one by the notification, or already shown one here: what was known of it went with the app when that was ended.
        val known = arguments?.getBoolean(EXTRA_LOOK) == true || savedInstanceState?.getBoolean(STATE_KNOWN) == true
        if (known && updates.state.value == State.Idle) updates.look()
        UpdateNotification.clear(view.context)
        if (savedInstanceState == null && updates.state.value !is State.Newer) comeIn(view)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                updates.state.collectLatest { state ->
                    if (state == State.Looking) lookingSince = SystemClock.uptimeMillis()
                    else delay(lookingSince + LOOK_MS - SystemClock.uptimeMillis())
                    if (shown == State.Looking && state != State.Looking) turn(view) else show(view, state)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        view?.let(ViewCompat::requestApplyInsets)
        view?.post { view?.let(::placePicture) }
    }

    override fun onDestroyView() {
        dots = null
        ground = null
        shown = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_INSTALL, installWhenReady)
        outState.putBoolean(STATE_LOOKED, looked)
        outState.putBoolean(STATE_KNOWN, updates.state.value.let { it is State.Newer || it == State.Looking })
    }

    /** No name in the bar, the page has its own; how the app looks for updates by itself is in the menu. */
    private fun dressBar(frame: ToolbarLayout) {
        frame.isExpandable = false
        frame.setTitle(null)
        frame.onFlatPage()
        // Clear, so that a newer version's picture reaches up behind it.
        ground = PictureGround(frame.context, UpdatePicture(frame.context)).also { frame.background = it }
        frame.seeThroughBar()
        // The page still has its name for TalkBack.
        requireActivity().title = getString(R.string.update_title)
        // After the library has set up its toolbar: that drops what was in the menu before.
        frame.toolbar.post {
            if (view == null || frame.toolbar.menu.findItem(R.id.update_menu_last) != null) return@post
            frame.toolbar.inflateMenu(R.menu.update)
        }
        frame.toolbar.setOnMenuItemClickListener(::onMenu)
    }

    private fun onMenu(item: MenuItem): Boolean {
        val ctx = requireContext()
        if (item.itemId == R.id.update_menu_auto) {
            SettingsActivity.open(requireActivity(), SettingsActivity.Page.UPDATE_AUTO)
            return true
        }
        val looked = ctx.graph.device[DeviceKeys.UPDATE_LOOKED]
        val lines = listOfNotNull(
            getString(R.string.update_last_text, BuildConfig.VERSION_NAME, whenSaid(ctx, installedAt(ctx))),
            if (looked > 0L) getString(R.string.update_checked, whenSaid(ctx, looked)) else null,
        )
        OneDialog(ctx).setTitle(R.string.update_last).setMessage(lines.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
        return true
    }

    /** The shares of the window that One UI gives the buttons, and the room under them. */
    private fun place(view: View) {
        val now = resources.configuration
        val density = resources.displayMetrics.density
        val upright = now.screenHeightDp >= now.screenWidthDp
        val quiet = !view.findViewById<View>(R.id.update_details).isVisible
        val under = if (quiet) now.screenHeightDp * FOOT_SHARE else if (upright) FOOT_DP else FOOT_LOW_DP
        view.findViewById<View>(R.id.update_foot).updatePadding(bottom = (under * density).roundToInt() + navigation)
        val alone = view.findViewById<View>(R.id.update_no).visibility == View.GONE
        view.findViewById<View>(R.id.update_buttons).updateLayoutParams {
            val foot = view.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            width = if (alone) (foot * if (upright) BUTTON_SHARE else BUTTON_LOW_SHARE).roundToInt() else ViewGroup.LayoutParams.MATCH_PARENT
        }
    }

    /** The picture's place: over all of the page's width at its top, square on a narrow screen; beside the words where the window lies on its side. */
    private fun placePicture(view: View) {
        val frame = activity?.findViewById<View>(R.id.settings_frame) ?: return
        val now = resources.configuration
        val newer = view.findViewById<View>(R.id.update_details).isVisible
        val beside = now.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wide = now.screenWidthDp > now.screenHeightDp * WIDE_FROM
        val high = if (!newer || beside || frame.width == 0) 0 else if (wide) frame.width / 2 else frame.width
        view.findViewById<View>(R.id.update_panel).isVisible = beside
        ground?.run {
            this.high = high
            up = view.findViewById<View>(R.id.update_scroll).scrollY
        }
        // The words begin under it; the page itself begins under the bar.
        val at = IntArray(2)
        val top = IntArray(2)
        view.getLocationInWindow(at)
        frame.getLocationInWindow(top)
        val room = if (beside) 0 else (high - (at[1] - top[1])).coerceAtLeast(0) + ThemeColors.dp(view.context, UNDER_PICTURE_DP).roundToInt()
        view.findViewById<View>(R.id.update_picture_room).run { if (layoutParams.height != room) updateLayoutParams { height = room } }
    }

    /** What was there while it looked, but for the light. */
    private fun asking(view: View) = listOf<View>(view.findViewById(R.id.update_name), view.findViewById(R.id.update_foot))

    /** The question goes, then the answer comes: to its end, however fast an update that has begun to download tells of itself. */
    private suspend fun turn(view: View) = withContext(NonCancellable) {
        for (part in asking(view)) part.animate().alpha(0f).setStartDelay(0).setDuration(GONE_MS).setInterpolator(null)
        delay(GONE_MS)
        // The page may have been left meanwhile.
        if (this@UpdateFragment.view !== view) return@withContext
        show(view, updates.state.value)
        answer(view)
    }

    /** What came of it comes up. */
    private fun answer(view: View) {
        val found = view.findViewById<View>(R.id.update_details)
        val first = if (found.isVisible) listOf(found) else emptyList()
        for (part in first + asking(view) + view.findViewById<View>(R.id.update_line_quiet)) {
            part.alpha = 0f
            part.animate().alpha(1f).setStartDelay(if (part.id == R.id.update_line_quiet) LATER_MS else 0).setDuration(FOUND_MS).setInterpolator(FOUND)
        }
    }

    /** Opened: the light grows out of the middle while it, the words and the button come up. */
    private fun comeIn(view: View) {
        view.findViewById<View>(R.id.update_glow).run {
            alpha = 0f
            scaleX = 0f
            scaleY = 0f
            animate().alpha(1f).setDuration(COME_MS).setInterpolator(COMING)
            // Its size takes longer than its strength.
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = GROW_MS
                interpolator = COMING
                addUpdateListener { scaleX = it.animatedValue as Float; scaleY = scaleX }
                start()
            }
        }
        for (part in asking(view)) part.run {
            alpha = 0f
            animate().alpha(1f).setDuration(COME_MS).setInterpolator(COMING)
        }
    }

    private fun show(view: View, state: State) {
        if (state == State.Looking) looked = true
        shown = state
        val newer = state as? State.Newer
        val details = view.findViewById<View>(R.id.update_details)
        view.findViewById<View>(R.id.update_quiet).isVisible = newer == null
        details.isVisible = newer != null
        if (newer == null) showQuiet(view, state) else showUpdate(view, newer)
        navigation = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        place(view)
        placePicture(view)
        // Not laid out yet, and the bar may still find its place.
        view.post { if (this.view === view) placePicture(view) }
        if (installWhenReady && state is State.Ready) {
            installWhenReady = false
            if (UpdateInstall.allowed(view.context)) updates.install()
        }
    }

    private fun showQuiet(view: View, state: State) {
        dots?.cancel()
        view.findViewById<TextView>(R.id.update_line_quiet).text = when {
            state == State.Newest && looked -> getString(R.string.update_newest)
            state == State.Unknown && looked -> getString(R.string.update_unknown)
            else -> null
        }
        view.findViewById<View>(R.id.update_progress).isVisible = false
        view.findViewById<View>(R.id.update_no).isVisible = false
        // Up to date: there is nothing more to do here.
        view.findViewById<View>(R.id.update_buttons).isInvisible = state == State.Newest && looked
        view.findViewById<View>(R.id.update_yes_place).isVisible = true
        yes.setText(getString(if (state == State.Unknown && looked) R.string.update_retry else R.string.update_check))
        yes.setBusy(state == State.Looking, getString(R.string.update_looking))
    }

    private fun showUpdate(view: View, state: State.Newer) {
        val update = state.update
        // Seen here: the main screen need not say it again.
        requireContext().graph.device[DeviceKeys.UPDATE_TOLD] = update.version
        view.findViewById<TextView>(R.id.update_new_name).text = getString(R.string.update_name, update.version)
        showHeading(view.findViewById(R.id.update_heading), state)
        val notes = view.findViewById<TextView>(R.id.update_notes)
        val indent = notes.paint.measureText("•  ").roundToInt()
        if (notes.tag != update.notes) {
            notes.tag = update.notes
            notes.text = ReleaseNotes.read(update.notes, indent, notes.context.getColor(R.color.update_dots))
        }
        notes.isVisible = notes.text.isNotEmpty()
        val facts = listOfNotNull(
            getString(R.string.update_fact_version, update.version),
            getString(R.string.update_fact_installed, BuildConfig.VERSION_NAME),
            if (update.size > 0) getString(R.string.update_fact_size, Sizes.short(update.size)) else null,
        )
        view.findViewById<TextView>(R.id.update_facts).text = ReleaseNotes.read(facts.joinToString("\n") { "- $it" }, indent, notes.context.getColor(R.color.update_dots))
        // Until it is fetched. Then the foot says what happens, and takes their room.
        for (part in listOf(R.id.update_rule, R.id.update_information, R.id.update_facts)) view.findViewById<View>(part).isVisible = state is State.Available
        showFoot(view, state)
    }

    private fun showHeading(heading: TextView, state: State.Newer) {
        val words = when (state) {
            is State.Available -> R.string.update_head_available
            is State.Fetching -> R.string.update_head_downloading
            is State.Ready -> R.string.update_head_ready
            is State.Installing -> R.string.update_head_installing
            is State.Failed -> if (state.why == UpdateCenter.Why.DOWNLOAD) R.string.update_head_no_download else R.string.update_head_no_install
        }
        if (heading.tag == words && dots?.isActive == true) return
        heading.tag = words
        dots?.cancel()
        if (state is State.Fetching || state is State.Installing) {
            val line = getString(words)
            dots = viewLifecycleOwner.lifecycleScope.launch { viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { heading.waitWith(line) } }
        } else {
            heading.contentDescription = null
            heading.setText(words)
        }
    }

    private fun showFoot(view: View, state: State.Newer) {
        val fetching = state as? State.Fetching
        val size = state.update.size
        val line = when (state) {
            is State.Available -> null
            is State.Fetching -> if (size > 0) getString(R.string.update_progress, Sizes.short((size * state.part).toLong()), Sizes.short(size)) else ""
            is State.Ready -> getString(R.string.update_closes)
            is State.Installing -> getString(R.string.update_closing)
            is State.Failed -> when (state.why) {
                UpdateCenter.Why.DOWNLOAD -> getString(R.string.update_failed_download)
                UpdateCenter.Why.INSTALL -> getString(R.string.update_failed_install)
                UpdateCenter.Why.OTHER_KEY -> getString(R.string.update_failed_key, state.update.version)
            }
        }
        view.findViewById<View>(R.id.update_progress).isVisible = line != null
        view.findViewById<TextView>(R.id.update_line).run {
            // Not every percent aloud.
            ViewCompat.setAccessibilityLiveRegion(this, if (fetching != null) View.ACCESSIBILITY_LIVE_REGION_NONE else View.ACCESSIBILITY_LIVE_REGION_POLITE)
            text = line
        }
        view.findViewById<TextView>(R.id.update_amount).run {
            isVisible = fetching != null
            if (fetching != null) text = getString(R.string.update_percent, (fetching.part * 100).toInt())
        }
        view.findViewById<SeslProgressBar>(R.id.update_bar).run {
            isVisible = fetching != null || state is State.Installing
            isIndeterminate = state is State.Installing
            if (fetching != null) progress = (fetching.part * 100).toInt()
        }
        // With Android at work there is nothing to tap, but the bar stays where it was.
        view.findViewById<View>(R.id.update_buttons).isInvisible = state is State.Installing
        view.findViewById<Button>(R.id.update_no).run {
            isVisible = true
            setText(
                when {
                    fetching != null -> R.string.queue_cancel
                    // This one will not be installed later either.
                    state is State.Failed && state.why == UpdateCenter.Why.OTHER_KEY -> android.R.string.ok
                    else -> R.string.update_later
                },
            )
        }
        val next = when (state) {
            is State.Available -> R.string.update_download
            is State.Ready -> R.string.update_install
            is State.Failed -> if (state.why == UpdateCenter.Why.OTHER_KEY) R.string.update_open_github else R.string.update_retry
            is State.Fetching, is State.Installing -> null
        }
        view.findViewById<View>(R.id.update_yes_place).isVisible = next != null
        yes.setBusy(false, "")
        if (next != null) yes.setText(getString(next))
    }

    /** The coloured button: what comes next. */
    private fun goOn() {
        when (val state = updates.state.value) {
            State.Idle, State.Newest, State.Unknown -> updates.look()
            State.Looking -> Unit
            is State.Available -> updates.download()
            is State.Ready -> install()
            is State.Failed -> when (state.why) {
                UpdateCenter.Why.DOWNLOAD -> updates.download()
                UpdateCenter.Why.INSTALL -> install()
                UpdateCenter.Why.OTHER_KEY -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${AppUpdates.REPO}/releases/latest"))) }
            }
            is State.Fetching, is State.Installing -> Unit
        }
    }

    /** Has it installed; Android's permission for that comes first, on its own page. */
    private fun install() {
        val ctx = requireContext()
        if (UpdateInstall.allowed(ctx)) return updates.install()
        OneDialog(ctx)
            .setTitle(R.string.update_allow_title)
            .setMessage(R.string.update_allow_text)
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.update_allow_open) { _, _ ->
                installWhenReady = true
                runCatching { allow.launch(UpdateInstall.allow(ctx)) }.onFailure { installWhenReady = false }
            }
            .show()
    }

    /** Back from Android's page: with the permission given the installation goes on by itself, once the update is known again. */
    private val allow = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installWhenReady = UpdateInstall.allowed(requireContext())
        if (installWhenReady && updates.state.value is State.Ready) {
            installWhenReady = false
            updates.install()
        }
    }

    private fun leave() = requireActivity().onBackPressedDispatcher.onBackPressed()

    companion object {
        /** The page is opened for a newer version that was found: it looks at once if the app no longer knows of it. */
        const val EXTRA_LOOK = "com.fahadali.onemusic.extra.UPDATE_LOOK"

        private const val STATE_INSTALL = "install"
        private const val STATE_LOOKED = "looked"
        private const val STATE_KNOWN = "known"

        private const val PANEL_CORNERS_DP = 24f

        /** The picture is half as high as wide from this width on, of the window's height, and as high as wide below it. */
        private const val WIDE_FROM = 0.5f
        private const val UNDER_PICTURE_DP = 24f

        /** The button that stands alone, of the page's width; the room under it, of the window's height, and under two. */
        private const val BUTTON_SHARE = 0.6f
        private const val BUTTON_LOW_SHARE = 0.4f
        private const val FOOT_SHARE = 0.05f
        private const val FOOT_DP = 20f
        private const val FOOT_LOW_DP = 10f

        /** One UI 9.5's times for this page: all of it coming up, the light growing, the question going and what came of it. */
        private const val COME_MS = 1000L
        private const val GROW_MS = 1500L
        private const val GONE_MS = 500L
        private const val FOUND_MS = 667L
        private const val LATER_MS = 133L
        private const val LOOK_MS = 1000L
        private val COMING = PathInterpolator(0.25f, 0f, 0.25f, 1f)
        private val FOUND = PathInterpolator(0.7f, 0f, 0.83f, 0.83f)

        /** A day and a time, "31 Dec, 10:21". */
        private fun whenSaid(context: Context, at: Long): String =
            DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

        private fun installedAt(context: Context): Long =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
    }
}
