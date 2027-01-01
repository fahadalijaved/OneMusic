package com.fahadali.onemusic.ui.settings

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.util.SeslMisc
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.scrobble.ScrobbleSiteId
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import com.fahadali.onemusic.update.UpdateCenter
import dev.oneuiproject.oneui.R as OneUiR
import dev.oneuiproject.oneui.preference.InsetPreferenceCategory
import dev.oneuiproject.oneui.preference.LayoutPreference
import dev.oneuiproject.oneui.widget.CardItemView
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The settings index. Each destination opens as its own page, including in a pop-over. */
class SettingsHomeFragment : SettingsPageFragment() {

    private lateinit var updates: CardItemView
    private val cards = mutableMapOf<String, CardItemView>()

    private fun summary(key: String, value: CharSequence?) {
        cards.getValue(key).summary = value
        findPreference<LayoutPreference>(key)?.summary = value
    }

    @SuppressLint("RestrictedApi")
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val screen = newScreen()
        val accent = if (SeslMisc.isColorPaletteApplied(ctx)) ThemeColors.attr(ctx, androidx.appcompat.R.attr.colorPrimary) else null
        val size = ThemeColors.dp(ctx, 24f).roundToInt()
        val inset = ThemeColors.dp(ctx, 3f).roundToInt()

        fun destination(keyName: String, page: Page, @DrawableRes glyph: Int, @ColorRes colour: Int, brandTint: Int? = null): CardItemView {
            val background = if (brandTint != null) ctx.getColor(colour) else accent ?: ctx.getColor(colour)
            val foreground = if (accent != null && ColorUtils.calculateContrast(Color.BLACK, accent) >
                ColorUtils.calculateContrast(Color.WHITE, accent)) Color.BLACK else Color.WHITE
            val disc = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(size, size)
                setColor(background)
            }
            val symbol = requireNotNull(ctx.getDrawable(glyph)).mutate().apply { setTint(brandTint ?: foreground) }
            val row = CardItemView(ctx).apply {
                title = getString(page.titleRes)
                iconSize = size
                icon = LayerDrawable(arrayOf(disc, symbol)).apply {
                    setLayerSize(1, size - inset * 2, size - inset * 2)
                    setLayerGravity(1, Gravity.CENTER)
                }
            }
            val preference = LayoutPreference(ctx, row).apply {
                key = keyName
                setTitle(page.titleRes)
                setAllowDividerAbove(true)
                setAllowDividerBelow(true)
                setOnPreferenceClickListener {
                    SettingsActivity.open(requireActivity(), page)
                    true
                }
            }
            row.setOnClickListener { preference.performClick() }
            cards[keyName] = row
            screen.addPreference(preference)
            return row
        }

        destination("account_youtube", Page.YOUTUBE_ACCOUNT, R.drawable.ic_youtube_music, R.color.settings_youtube_music, Color.WHITE)
        destination("spotify", Page.SPOTIFY, R.drawable.ic_spotify, R.color.settings_spotify, Color.BLACK)
        destination("scrobbling", Page.SCROBBLING, OneUiR.drawable.ic_oui_equalizer, R.color.settings_pink)
        screen.addPreference(InsetPreferenceCategory(ctx))
        destination("group_playback", Page.PLAYBACK, OneUiR.drawable.ic_oui_control_play, R.color.settings_green)
        destination("group_audio", Page.AUDIO, OneUiR.drawable.ic_oui_headphones, R.color.settings_violet)
        destination("group_player", Page.PLAYER, OneUiR.drawable.ic_oui_audio_filled, R.color.settings_pink)
        screen.addPreference(InsetPreferenceCategory(ctx))
        destination("group_playlists", Page.PLAYLISTS, OneUiR.drawable.ic_oui_list_audio, R.color.settings_orange)
        destination("downloads", Page.DOWNLOADS, OneUiR.drawable.ic_oui_download, R.color.settings_teal)
        destination("storage", Page.STORAGE, OneUiR.drawable.ic_oui_folder_outline, R.color.settings_blue)
        screen.addPreference(InsetPreferenceCategory(ctx))
        destination("group_look", Page.DISPLAY, OneUiR.drawable.ic_oui_brightness, R.color.settings_green)
        updates = destination("group_general", Page.NOTIFICATIONS_UPDATES, OneUiR.drawable.ic_oui_notification, R.color.settings_violet)
        screen.addPreference(InsetPreferenceCategory(ctx))
        destination("report", Page.REPORT, OneUiR.drawable.ic_oui_message, R.color.settings_orange)
        destination("about", Page.ABOUT, OneUiR.drawable.ic_oui_info_outline, R.color.settings_blue)
        screen.addBottomInset()
        preferenceScreen = screen
    }

    /** The YouTube Music row's value: the identity in use, Sign in again, or Not signed in. */
    private fun accountSummary(state: AccountState): CharSequence? = when (state) {
        AccountState.Restoring -> null
        AccountState.SignedOut -> getString(R.string.account_not_signed_in)
        is AccountState.Expired -> getString(R.string.account_sign_in_again)
        is AccountState.SignedIn -> state.profile.name.ifBlank { state.account.name }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        summary("spotify", getString(R.string.spotify_settings_summary))
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val graph = requireContext().graph
                launch { graph.accounts.state.collect { summary("account_youtube", accountSummary(it)) } }
                launch {
                    graph.scrobbler.load()
                    graph.scrobbler.logins.collect { logins ->
                        val names = ScrobbleSiteId.entries.filter { logins.of(it) != null }
                            .map { getString(if (it == ScrobbleSiteId.LASTFM) R.string.scrobble_lastfm else R.string.scrobble_listenbrainz) }
                        summary("scrobbling", names.joinToString(", ").ifEmpty { getString(R.string.scrobble_signed_out) })
                    }
                }
                launch {
                    DownloadsSettingsFragment.rowSummaries(requireContext(), graph.downloadsPort, graph.settings).collect { summary("downloads", it) }
                }
                graph.updates.state.collect { updates.showBadge = it is UpdateCenter.State.Newer }
            }
        }
    }
}
