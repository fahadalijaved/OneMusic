package com.fahadali.onemusic.ui.spotify

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.account.AccountHeaderPreference
import com.fahadali.onemusic.ui.account.DangerPreference
import com.fahadali.onemusic.ui.settings.InfoPreference
import com.fahadali.onemusic.ui.settings.SettingsPageFragment

/** Spotify uses the same account header and preference groups as YouTube Music. */
abstract class SpotifyPreferencePage : SettingsPageFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = newScreen()
    }

    protected fun PreferenceScreen.header(name: String, line: String) {
        val size = resources.getDimensionPixelSize(R.dimen.account_header_avatar)
        val disc = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(context.getColor(R.color.settings_green))
            setSize(size, size)
        }
        val glyph = requireNotNull(context.getDrawable(R.drawable.ic_music_import)).mutate().apply { setTint(Color.WHITE) }
        val logo = LayerDrawable(arrayOf(disc, glyph)).apply {
            val inset = size / 5
            setLayerInset(1, inset, inset, inset, inset)
        }
        addPreference(AccountHeaderPreference(context, logo = logo).apply {
            layoutResource = R.layout.pref_spotify_header
            key = "account_header"
            title = name
            summary = line
        })
    }

    protected fun PreferenceScreen.section(title: String? = null, build: PreferenceGroup.() -> Unit) {
        val category = group(title)
        addPreference(category)
        category.build()
    }

    protected fun PreferenceGroup.row(
        id: String,
        label: String,
        detail: String? = null,
        danger: Boolean = false,
        tap: (() -> Unit)? = null,
    ): Preference {
        val pref = when {
            tap == null -> InfoPreference(context)
            danger -> DangerPreference(context)
            else -> Preference(context)
        }
        pref.key = id
        pref.title = label
        pref.summary = detail
        pref.isPersistent = false
        pref.isIconSpaceReserved = false
        pref.isSingleLineTitle = false
        if (tap != null) pref.setOnPreferenceClickListener { tap(); true }
        addPreference(pref)
        return pref
    }
}
