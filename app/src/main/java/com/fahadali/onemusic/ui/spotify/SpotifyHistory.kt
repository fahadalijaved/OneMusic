package com.fahadali.onemusic.ui.spotify

import android.content.Context
import android.text.format.DateUtils
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.ui.spotify.SpotifyScanService.Status.Imported

/** Last observed state, never inferred from a playlist on disk or a public playlist link. */
internal class SpotifyHistory(private val device: SettingsStore) {
    fun checked(signedIn: Boolean) {
        device[DeviceKeys.SPOTIFY_SIGNED_IN] = signedIn
        device[DeviceKeys.SPOTIFY_CHECKED] = System.currentTimeMillis()
    }

    fun record(result: Imported) {
        device[DeviceKeys.SPOTIFY_ADDED] = result.added
        device[DeviceKeys.SPOTIFY_UNMATCHED] = result.unmatched
        device[DeviceKeys.SPOTIFY_INCOMPLETE] = result.incomplete
        device[DeviceKeys.SPOTIFY_PARTIAL] = result.partial
        device[DeviceKeys.SPOTIFY_IMPORTED] = System.currentTimeMillis()
    }

    data class Status(val account: String, val checked: String, val imported: String, val result: String?)

    fun status(context: Context): Status {
        fun date(time: Long) = DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or
            DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
        val checked = device[DeviceKeys.SPOTIFY_CHECKED]
        val account = when {
            checked == 0L -> R.string.spotify_account_unknown
            device[DeviceKeys.SPOTIFY_SIGNED_IN] -> R.string.spotify_signed_in
            else -> R.string.spotify_signed_out
        }
        val detail = if (checked == 0L) context.getString(R.string.spotify_description)
            else context.getString(R.string.spotify_checked, date(checked))
        val last = device[DeviceKeys.SPOTIFY_IMPORTED]
        val summary = Imported(device[DeviceKeys.SPOTIFY_ADDED], device[DeviceKeys.SPOTIFY_UNMATCHED],
            device[DeviceKeys.SPOTIFY_INCOMPLETE], device[DeviceKeys.SPOTIFY_PARTIAL])
        return Status(context.getString(account), detail,
            if (last == 0L) context.getString(R.string.spotify_never_imported) else context.getString(R.string.spotify_last_import, date(last)),
            if (last == 0L) null else summary.summary(context))
    }
}
