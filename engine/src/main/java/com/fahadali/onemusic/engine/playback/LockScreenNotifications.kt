package com.fahadali.onemusic.engine.playback

import android.app.Notification
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * The playback notification as [inner] makes it, shown on the lock screen or kept off it as Settings say ([shown]: Lock-screen
 * controls). Off, the notification is secret on a locked phone: neither it nor its controls show there until the phone is unlocked.
 * The later versions of the notification [inner] posts by itself (a cover loaded after the first one) follow the same rule.
 */
@OptIn(UnstableApi::class)
class LockScreenNotifications(
    private val inner: MediaNotification.Provider,
    private val shown: () -> Boolean,
) : MediaNotification.Provider {

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val made = inner.createNotification(mediaSession, mediaButtonPreferences, actionFactory) { changed ->
            onNotificationChangedCallback.onNotificationChanged(apply(changed))
        }
        return apply(made)
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
        inner.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo = inner.notificationChannelInfo

    private fun apply(notification: MediaNotification): MediaNotification {
        notification.notification.visibility = visibility(shown())
        return notification
    }

    companion object {
        /** The notification's visibility on a locked phone: public with Lock-screen controls on, secret with them off. */
        fun visibility(shown: Boolean): Int = if (shown) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET
    }
}
