package com.fahadali.onemusic.ui.common

import androidx.appcompat.app.AppCompatDelegate
import com.fahadali.onemusic.engine.settings.ThemeModes

/** Light, dark, or as the phone is set: the stored theme mode ([ThemeModes]) applied to every screen through AppCompat. */
object ThemeMode {

    fun nightMode(mode: String): Int = when (mode) {
        ThemeModes.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        ThemeModes.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    /** Sets the night mode for [mode]; open screens are recreated by AppCompat when it changes. */
    fun apply(mode: String) {
        val night = nightMode(mode)
        if (AppCompatDelegate.getDefaultNightMode() != night) AppCompatDelegate.setDefaultNightMode(night)
    }
}
