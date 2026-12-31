package com.fahadali.onemusic.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.scrobble.ListenBrainz
import com.fahadali.onemusic.engine.scrobble.ScrobbleAnswer
import com.fahadali.onemusic.engine.scrobble.ScrobbleSiteId
import com.fahadali.onemusic.engine.scrobble.Scrobbler
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.google.android.material.textfield.TextInputLayout
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import java.io.IOException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Settings > Accounts > Scrobbling (res/xml/prefs_scrobble.xml): Last.fm and ListenBrainz. Last.fm's own page asks whether OneMusic may
 * scrobble, and coming back from it finishes the sign-in; ListenBrainz takes the user token its site shows.
 */
class ScrobbleFragment : SettingsPageFragment(), SettingsActivity.Busy {

    private val scrobbler: Scrobbler get() = requireContext().graph.scrobbler
    private lateinit var rows: Map<ScrobbleSiteId, Preference>

    /** Last.fm's page is open for this token. */
    private var lastFmToken: String? = null

    /** Questions to the sites under way: a sign-in is answered once only. */
    private var asking = 0

    override val isBusy: Boolean get() = asking > 0

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_scrobble)
        lastFmToken = savedInstanceState?.getString(STATE_TOKEN)
        rows = ScrobbleSiteId.entries.associateWith { site ->
            requireNotNull(findPreference<Preference>(site.word)).apply {
                isVisible = scrobbler.offered(site)
                setSummaryUpdatable(true)
                setOnPreferenceClickListener { tapped(site); true }
            }
        }
        val settings = requireContext().graph.settings
        requireNotNull(findPreference<TwoStatePreference>("main_artist")).apply {
            isChecked = settings[Keys.SCROBBLE_MAIN_ARTIST]
            setOnPreferenceChangeListener { _, on ->
                settings[Keys.SCROBBLE_MAIN_ARTIST] = on as Boolean
                true
            }
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            scrobbler.load()
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(scrobbler.logins, scrobbler.trouble, ::Pair).collect { (logins, trouble) ->
                    for ((site, row) in rows) row.summary = line(logins.of(site)?.name, trouble[site], site)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (lastFmToken != null) ask(ScrobbleSiteId.LASTFM) { finishLastFm() }
        // Back from the site, perhaps with the email address verified.
        for (site in scrobbler.trouble.value.keys) viewLifecycleOwner.lifecycleScope.launch { scrobbler.retry(site) }
    }

    /** Whether the listener has said yes on Last.fm's page by now; until then the page can be gone back to with the row. */
    private suspend fun finishLastFm(): Boolean {
        val token = lastFmToken ?: return false
        val done = scrobbler.finishLastFm(token)
        if (done) {
            lastFmToken = null
            welcome(ScrobbleSiteId.LASTFM)
        } else {
            view?.snack(R.string.scrobble_lastfm_not_yet)
        }
        return done
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        lastFmToken?.let { outState.putString(STATE_TOKEN, it) }
    }

    /** A site's row: who is signed in, and what keeps the site from taking songs. */
    private fun line(name: String?, trouble: ScrobbleAnswer?, site: ScrobbleSiteId): String = when {
        name == null -> if (trouble == ScrobbleAnswer.SIGNED_OUT) getString(R.string.scrobble_signed_out_by, nameOf(site)) else getString(R.string.scrobble_signed_out)
        trouble == ScrobbleAnswer.EMAIL -> getString(R.string.scrobble_needs_email, name)
        trouble == ScrobbleAnswer.ON_HOLD -> getString(R.string.scrobble_on_hold, name, nameOf(site))
        else -> name
    }

    /** The site takes no songs yet: why, and the page to put it right on. */
    private fun explain(site: ScrobbleSiteId, trouble: ScrobbleAnswer) {
        OneDialog(requireContext())
            .setTitle(getString(R.string.scrobble_trouble_title, nameOf(site)))
            .setMessage(if (trouble == ScrobbleAnswer.EMAIL) R.string.scrobble_trouble_email else R.string.scrobble_trouble_hold)
            .setNeutralButton(R.string.scrobble_sign_out) { _, _ -> confirmSignOut(site) }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.scrobble_token_page) { _, _ -> open(if (trouble == ScrobbleAnswer.EMAIL) ListenBrainz.ACCOUNT_PAGE else ListenBrainz.CONTACT_PAGE) }
            .show()
    }

    private fun tapped(site: ScrobbleSiteId) {
        val trouble = scrobbler.trouble.value[site]
        when {
            scrobbler.logins.value.of(site) != null && trouble != null -> explain(site, trouble)
            scrobbler.logins.value.of(site) != null -> confirmSignOut(site)
            site == ScrobbleSiteId.LASTFM -> ask(site) {
                if (lastFmToken != null && finishLastFm()) return@ask
                val (token, page) = scrobbler.startLastFm()
                if (open(page)) {
                    lastFmToken = token
                    // Over the site's own page, which is another app's.
                    Toast.makeText(requireContext(), R.string.scrobble_lastfm_waiting, Toast.LENGTH_LONG).show()
                }
            }
            else -> askToken()
        }
    }

    private fun confirmSignOut(site: ScrobbleSiteId) {
        OneDialog(requireContext())
            .setTitle(getString(R.string.scrobble_sign_out_title, nameOf(site)))
            .setMessage(R.string.scrobble_sign_out_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.scrobble_sign_out) { _, _ -> viewLifecycleOwner.lifecycleScope.launch { scrobbler.signOut(site) } }
            .show()
    }

    /** The token's dialog stays until the site has taken it, so a wrong one can be put right. */
    private fun askToken() {
        val body = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_token, null)
        val field = body.findViewById<EditText>(R.id.token_field)
        val box = body.findViewById<TextInputLayout>(R.id.token_box)
        // Another try: what was wrong with the last one no longer stands under it.
        field.doAfterTextChanged { box.isErrorEnabled = false }
        val dialog = OneDialog(requireContext())
            .setTitle(R.string.scrobble_listenbrainz)
            .setMessage(R.string.scrobble_token_message)
            .setView(body)
            .setNeutralButton(R.string.scrobble_token_page, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.scrobble_sign_in, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { open(ListenBrainz.TOKEN_PAGE) }
        val sign = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        // The keyboard's own Done signs in as well.
        field.setOnEditorActionListener { _, _, _ -> sign.isEnabled && sign.performClick() }
        sign.setOnClickListener {
            if (field.text.isBlank()) return@setOnClickListener
            sign.isEnabled = false
            ask(ScrobbleSiteId.LISTENBRAINZ, always = { sign.isEnabled = true }, failed = { box.error = it }) {
                if (scrobbler.signInListenBrainz(field.text.toString())) {
                    dialog.dismiss()
                    welcome(ScrobbleSiteId.LISTENBRAINZ)
                } else {
                    box.error = getString(R.string.scrobble_token_wrong)
                }
            }
        }
    }

    /** Runs [work], which asks [site] something; with no answer [failed] says so. */
    private fun ask(site: ScrobbleSiteId, always: () -> Unit = {}, failed: (String) -> Unit = { view?.snack(it) }, work: suspend () -> Unit) {
        asking++
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                work()
            } catch (_: IOException) {
                failed(getString(R.string.scrobble_failed, nameOf(site)))
            } finally {
                always()
                asking--
                (activity as? SubPageActivity)?.reopenInOtherForm()
            }
        }
    }

    private fun welcome(site: ScrobbleSiteId) {
        val name = scrobbler.logins.value.of(site)?.name ?: return
        view?.snack(getString(R.string.scrobble_welcome, nameOf(site), name))
    }

    private fun open(page: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, page.toUri()))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private fun nameOf(site: ScrobbleSiteId) = getString(if (site == ScrobbleSiteId.LASTFM) R.string.scrobble_lastfm else R.string.scrobble_listenbrainz)

    private companion object {
        const val STATE_TOKEN = "lastfm_token"
    }
}
