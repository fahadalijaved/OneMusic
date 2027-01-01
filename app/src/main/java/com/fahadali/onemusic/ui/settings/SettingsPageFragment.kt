package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.util.SeslRoundedCorner
import androidx.appcompat.widget.SeslSwitchBar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.doAfterTextChanged
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.SeslPreferenceCaption
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.leaveTopRoom
import com.fahadali.onemusic.ui.common.opensClosed
import com.fahadali.onemusic.ui.detail.FloatingPageBar
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.preference.InsetPreferenceCategory
import dev.oneuiproject.oneui.preference.SwitchBarPreference
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.design.R as OuiR

/**
 * A settings page: the library's preference list as One UI draws it (titled groups of rounded rows on the page colour), with what
 * every page needs on top of it:
 *  - the list runs under the gesture bar and its end scrolls clear of it, with the page colour (not the rows' colour) below the last
 *    group and in SESL's bottom fade;
 *  - the page opens with its large title closed, and it can be pulled open;
 *  - nothing is stored by the preference framework: pages read and write the app's settings store themselves. A page calls
 *    [newScreen] or [inflateScreen] first, which point the framework at [NoStorage].
 */
abstract class SettingsPageFragment : PreferenceFragmentCompat() {

    private companion object {
        val SLIDER_BUTTONS = intArrayOf(OuiR.id.add_button, OuiR.id.delete_button)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val list = listView
        val ctx = requireContext()
        // The bottom inset category draws the last group's rounded corners.
        list.seslSetLastRoundedCorner(false)
        val page = ThemeColors.attr(ctx, androidx.appcompat.R.attr.roundedCornerColor)
        list.seslSetFadingEdgeColor(page)
        list.dissolveAtEnds(underBar = false)
        list.seslSetFillBottomColor(page)
        // The list's own background is the rows' colour: below the last group the page colour is drawn instead.
        val paint = Paint().apply { color = page }
        val top = SeslRoundedCorner.ROUNDED_CORNER_TOP_LEFT or SeslRoundedCorner.ROUNDED_CORNER_TOP_RIGHT
        val corners = SeslRoundedCorner(ctx).apply {
            roundedCorners = top
            setRoundedCornerColor(top, page)
        }
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                // Above the first group, where the bar floats over the page.
                parent.findViewHolderForAdapterPosition(0)?.itemView?.let { if (it.top > 0) c.drawRect(0f, 0f, parent.width.toFloat(), it.top.toFloat(), paint) }
                val last = (parent.adapter?.itemCount ?: 0) - 1
                if (last < 0) return
                for (i in 0 until parent.childCount) {
                    val child = parent.getChildAt(i)
                    if (parent.getChildAdapterPosition(child) == last) {
                        c.drawRect(0f, child.bottom.toFloat(), parent.width.toFloat(), parent.height.toFloat(), paint)
                        return
                    }
                }
            }

            // A page that starts with a card and no title over it: a title's group has its corners rounded by the library, the list's own
            // first rows had them from the page's frame, which the floating bar lets run on.
            override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                if (!startsWithCard()) return
                val first = parent.findViewHolderForAdapterPosition(0)?.itemView ?: return
                corners.drawRoundedCorner(Rect(first.left, first.top, first.right, first.bottom), c)
            }
        })
        // A slider row's less and more are plain glyphs: the library paints them red and green.
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                for (id in SLIDER_BUTTONS) view.findViewById<ImageView>(id)?.imageTintList = ColorStateList.valueOf(ThemeColors.textPrimary(view.context))
                name(view)
                // One UI 9.5 has a little air over a row's second line.
                if (view.findViewById<View>(androidx.preference.R.id.title_frame) != null) view.findViewById<View>(android.R.id.summary)
                    ?.updatePaddingRelative(top = ThemeColors.dp(view.context, 1f).roundToInt())
                // A grey explanation is no heading: TalkBack read it out as one.
                val at = list.getChildAdapterPosition(view)
                @Suppress("RestrictedApi")
                if (at >= 0 && (list.adapter as? PreferenceGroupAdapter)?.getItem(at) is SeslPreferenceCaption) ViewCompat.setAccessibilityHeading(view, false)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit

            /** What TalkBack is not told by the library: which setting a slider with its less and more is for, and the page's main switch. */
            private fun name(row: View) {
                val name = row.findViewById<TextView>(android.R.id.title)?.text
                val slider = row.findViewById<View>(OuiR.id.seekbar)
                val value = row.findViewById<TextView>(OuiR.id.seekbar_value)
                if (slider != null && value != null) {
                    // Its value as the page writes it ("Original", "+0.5 s"), not as a part of a hundred.
                    if (slider.contentDescription == null) value.doAfterTextChanged { ViewCompat.setStateDescription(slider, it?.ifBlank { null }?.toString()) }
                    ViewCompat.setStateDescription(slider, value.text.ifBlank { null })
                    slider.contentDescription = name
                    row.findViewById<View>(OuiR.id.add_button)?.contentDescription = getString(R.string.slider_more, name)
                    row.findViewById<View>(OuiR.id.delete_button)?.contentDescription = getString(R.string.slider_less, name)
                }
                val at = list.getChildAdapterPosition(row)
                @Suppress("RestrictedApi")
                val item = if (at >= 0) (list.adapter as? PreferenceGroupAdapter)?.getItem(at) else null
                if (item is SwitchBarPreference) (row as? SeslSwitchBar)?.setSessionDescription(item.title?.toString())
            }
        })
        // Edge to edge: the list reaches the bottom of the screen; its end stays clear of the gesture bar.
        list.clipToPadding = false
        val basePadding = list.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, basePadding + (nav - ime).coerceAtLeast(0))
            insets
        }
        ViewCompat.requestApplyInsets(view)
        activity?.findViewById<ToolbarLayout>(R.id.settings_frame)?.let { frame ->
            FloatingPageBar(frame, list, pageColor = page, setTopRoom = list::leaveTopRoom)
        }
        activity?.findViewById<ToolbarLayout>(R.id.settings_frame)?.opensClosed(list)
        if (savedInstanceState == null) activity?.intent?.getIntArrayExtra(SettingsActivity.EXTRA_PLACE)?.takeIf { it.size == 2 }?.let { place ->
            (list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(place[0], place[1])
        }
    }

    /** Asked as the page is drawn: some pages have their rows only once they know what to show, and may get others later. */
    private fun startsWithCard(): Boolean {
        val first = preferenceScreen?.takeIf { it.preferenceCount > 0 }?.getPreference(0)
        return first != null && first !is PreferenceCategory && first !is SwitchBarPreference
    }

    /** An empty page, kept out of the preference framework's storage. */
    protected fun newScreen(): PreferenceScreen {
        preferenceManager.preferenceDataStore = NoStorage
        return preferenceManager.createPreferenceScreen(requireContext())
    }

    /** The page from [xml], kept out of the preference framework's storage. */
    protected fun inflateScreen(xml: Int) {
        preferenceManager.preferenceDataStore = NoStorage
        setPreferencesFromResource(xml, null)
        unstored(preferenceScreen)
    }

    /** A titled group: its title on the page colour (a heading for TalkBack), its rows in one rounded group. */
    protected fun group(title: CharSequence?) = HeadingCategory(requireContext()).apply {
        this.title = title
        isIconSpaceReserved = false
    }

    /** Grey text on the page colour under the group before it. */
    protected fun caption(text: CharSequence) = SeslPreferenceCaption(requireContext()).apply {
        title = text
        isPersistent = false
    }

    /** Ends the page: rounds the last group's bottom corners and leaves a gap under it. Added last ([order] 1000). */
    protected fun PreferenceScreen.addBottomInset() {
        addPreference(
            InsetPreferenceCategory(context).apply {
                key = "bottom_inset"
                order = 1000
                seslSetSubheaderRoundedBackground(SeslRoundedCorner.ROUNDED_CORNER_BOTTOM_LEFT or SeslRoundedCorner.ROUNDED_CORNER_BOTTOM_RIGHT)
            }
        )
    }

    /** Every preference under [group] (and [group] itself) is kept out of the preference framework's own storage. */
    private fun unstored(group: PreferenceGroup) {
        group.isPersistent = false
        for (i in 0 until group.preferenceCount) {
            val p: Preference = group.getPreference(i)
            if (p is PreferenceGroup) unstored(p) else p.isPersistent = false
        }
    }
}

/**
 * Where the preference framework would store a row's value: nowhere. Rows start from what a page sets on them and report changes to
 * the page, which keeps them in the app's settings store (its only writer). Without this, rows inflated from XML would write their
 * starting values to a second prefs file.
 */
object NoStorage : PreferenceDataStore() {
    override fun putString(key: String, value: String?) = Unit
    override fun putStringSet(key: String, values: Set<String>?) = Unit
    override fun putInt(key: String, value: Int) = Unit
    override fun putLong(key: String, value: Long) = Unit
    override fun putFloat(key: String, value: Float) = Unit
    override fun putBoolean(key: String, value: Boolean) = Unit
}

/** A group whose title TalkBack reads as a heading, so a long page can be skimmed by headings. */
class HeadingCategory @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : PreferenceCategory(context, attrs) {
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.findViewById(android.R.id.title)?.let { ViewCompat.setAccessibilityHeading(it, !title.isNullOrEmpty()) }
    }
}
