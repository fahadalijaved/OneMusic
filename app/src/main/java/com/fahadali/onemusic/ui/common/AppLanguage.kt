package com.fahadali.onemusic.ui.common

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * The app's own language, through AppCompat's per-app locales. On Android 13 and later the system keeps the choice (Settings > Apps >
 * OneMusic > Language, listed from res/xml/locales_config.xml); below 13 AppCompat stores it itself (AppLocalesMetadataHolderService
 * with autoStoreLocales in the manifest). Changing it recreates the open screens.
 *
 * [SUPPORTED] must match res/xml/locales_config.xml and the values-* folders.
 */
object AppLanguage {

    /** BCP-47 tags of the languages the app has strings for. */
    val SUPPORTED = listOf("en")

    /** The chosen language's tag, or null when the app follows the phone's language. */
    fun current(): String? = AppCompatDelegate.getApplicationLocales().takeIf { !it.isEmpty }?.get(0)?.toLanguageTag()

    /** [tag]'s name in its own language ("English", "Deutsch"), or [sameAsPhone] for null (the app follows the phone). */
    fun label(tag: String?, sameAsPhone: String): String {
        if (tag == null) return sameAsPhone
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
    }

    /** Uses [tag] for the app, or the phone's language when [tag] is null. */
    fun set(tag: String?) {
        require(tag == null || tag in SUPPORTED) { "unsupported language $tag" }
        AppCompatDelegate.setApplicationLocales(
            if (tag == null) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
        )
    }
}
