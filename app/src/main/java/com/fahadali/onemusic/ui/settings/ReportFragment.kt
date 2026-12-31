package com.fahadali.onemusic.ui.settings

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.report.ProblemReport
import com.fahadali.onemusic.share.ShareFiles
import com.fahadali.onemusic.ui.common.snack
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Report a problem (res/xml/prefs_report.xml): the form on GitHub, and the details to add to it ([ProblemReport]), which are
 * shown first to whoever wants to see them. The app sends nothing itself.
 */
class ReportFragment : SettingsPageFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_report)
        tap("report_github") {
            try {
                startActivity(ProblemReport.onGitHub())
            } catch (_: ActivityNotFoundException) {
                view?.snack(R.string.report_no_browser)
            }
        }
        tap("report_share") { share() }
        tap("report_view") { SettingsActivity.open(requireActivity(), SettingsActivity.Page.REPORT_TEXT) }
        preferenceScreen.addBottomInset()
    }

    private fun share() {
        val ctx = requireContext()
        lifecycleScope.launch {
            val text = ProblemReport.text(ctx)
            val file = withContext(Dispatchers.IO) {
                File(ShareFiles.dir(ctx).apply { mkdirs() }, ShareFiles.REPORT).also { it.writeText(text) }
            }
            startActivity(ShareFiles.chooser(ctx, file, "text/plain", getString(R.string.report_share)))
        }
    }

    private fun tap(key: String, act: () -> Unit) {
        requireNotNull(findPreference<Preference>(key)).setOnPreferenceClickListener { act(); true }
    }
}

/** What the report's file says, straight on the page. */
class ReportTextFragment : ReadingFragment() {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch { show(ProblemReport.text(view.context)) }
    }
}
