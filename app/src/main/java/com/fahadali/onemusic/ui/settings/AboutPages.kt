package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.detail.FloatingPageBar
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * Credits: the app's NOTICE (where OneMusic comes from, its licence, the third-party parts in it), as it ships in the APK, laid out as
 * a settings page: each NOTICE section under its own heading, a row per paragraph or list item. The repository-only parts are left out
 * ([LegalText.noticeSections]).
 */
class CreditsFragment : SettingsPageFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val screen = newScreen()
        LegalText.noticeSections(LegalText.read(ctx, LegalText.NOTICE)).forEachIndexed { s, section ->
            screen.addPreference(group(section.title).apply { key = "credits_$s" })
            section.rows.forEachIndexed { r, row ->
                screen.addPreference(TextBlockPreference(ctx).apply {
                    key = "credits_${s}_$r"
                    title = row
                })
            }
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }
}

/** Open-source licences: every library in the app, grouped by licence. A row opens the library's licence text. */
class LicencesFragment : SettingsPageFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val screen = newScreen()
        for (licence in OpenSourceLibraries.Licence.entries) {
            val libraries = OpenSourceLibraries.all.filter { it.licence == licence }.sortedBy { it.name.lowercase() }
            if (libraries.isEmpty()) continue
            screen.addPreference(group(getString(licence.nameRes)).apply { key = "licence_${licence.name}" })
            for (library in libraries) {
                screen.addPreference(Preference(ctx).apply {
                    key = "library_${library.name}"
                    title = library.name
                    summary = library.by
                    isIconSpaceReserved = false
                    setOnPreferenceClickListener { openLicence(getString(licence.nameRes), library.text, subtitle = library.name); true }
                })
            }
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }
}

/** A long text to read, straight on the page ([layout]: one that scrolls); it can be selected and copied. */
abstract class ReadingFragment(@LayoutRes layout: Int = R.layout.fragment_licence) : Fragment(layout) {

    protected fun show(text: CharSequence) {
        view?.findViewById<TextView>(R.id.licence_text)?.text = text
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val scroll = view as NestedScrollView
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        activity?.findViewById<ToolbarLayout>(R.id.settings_frame)?.let { frame ->
            frame.setExpanded(false, false)
            FloatingPageBar(
                frame,
                list = null,
                scrolled = { range -> scroll.scrollY.coerceAtMost(range) },
                pageColor = ThemeColors.attr(view.context, androidx.appcompat.R.attr.roundedCornerColor),
            ) { room -> scroll.updatePadding(top = room) }
        }
    }
}

/**
 * One licence's text. The Intent names the text ([EXTRA_TEXT]), the page's title (the licence's name) and, for a library's licence, the
 * library as the subtitle.
 */
class LicenceTextFragment : ReadingFragment() {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val file = arguments?.getString(EXTRA_TEXT) ?: OpenSourceLibraries.GPL_TEXT
        show(LegalText.paragraphs(LegalText.read(view.context, LegalText.licence(file))).joinToString("\n\n"))
    }

    companion object {
        /** The file name in assets/legal/licenses. */
        const val EXTRA_TEXT = "com.fahadali.onemusic.extra.LICENCE_TEXT"
    }
}

internal fun Fragment.openLicence(title: String, file: String, subtitle: String? = null) =
    SettingsActivity.open(requireActivity(), SettingsActivity.Page.LICENCE_TEXT) {
        putExtra(SettingsActivity.EXTRA_TITLE, title)
        if (subtitle != null) putExtra(SettingsActivity.EXTRA_SUBTITLE, subtitle)
        putExtra(LicenceTextFragment.EXTRA_TEXT, file)
    }

/** Reading text in a group (layout pref_text_block), a row of its own: not a button, in the colour of reading text. */
private class TextBlockPreference(context: Context) : Preference(context) {
    init {
        layoutResource = R.layout.pref_text_block
        isSelectable = false
        isIconSpaceReserved = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.isClickable = false
        (holder.findViewById(android.R.id.title) as? TextView)?.setTextColor(context.getColor(R.color.text_reading))
    }
}
