package com.fahadali.onemusic.open

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import com.fahadali.onemusic.engine.playback.BluetoothStart
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph

/**
 * A headset's or car's play button with OneMusic not running: it starts the service, which goes on with the last queue. With
 * "Bluetooth can start the music" off, one that comes while a Bluetooth output is connected does not: a car that presses play by itself
 * cannot be told from a person's press before the service runs.
 */
@OptIn(UnstableApi::class)
class PlayButtonReceiver : MediaButtonReceiver() {
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean =
        context.graph.settings[Keys.BLUETOOTH_STARTS_MUSIC] || !BluetoothStart.hasBluetooth(context)
}
