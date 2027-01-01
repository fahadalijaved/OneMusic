package com.fahadali.onemusic.ui.spotify

import android.os.SystemClock
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.playback.client.PositionReading
import org.json.JSONObject

/** Interpret Soloist state and incremental events without replacing metadata on a pause or seek. */
internal fun ConnectPlayer.event(
    message: JSONObject,
    now: Long = SystemClock.elapsedRealtime(),
    wallTime: Long = System.currentTimeMillis(),
): ConnectPlayer {
    val type = message.optString("type")
    val selected = message.optBoolean("is_active", active)
    when (type) {
        "auth_state" -> return if (message.optBoolean("logged_in")) copy(paired = true, active = selected) else ConnectPlayer()
        "device_changed" -> return copy(active = selected)
        "queue_changed" -> {
            val next = message.optJSONArray("upcoming") ?: return this
            return copy(upcoming = (0 until minOf(next.length(), 10)).mapNotNull { i ->
                next.optJSONObject(i)?.optJSONObject("item")?.let(::entry)?.takeIf { it.title.isNotBlank() }
            })
        }
        "options_changed", "playback_state", "get_state", "state", "track_changed", "playback_changed", "position_sync" -> Unit
        else -> return this
    }
    if (message.optString("status") == "stopped" || message.has("item") && message.isNull("item")) {
        return ConnectPlayer(paired = paired, active = selected)
    }
    val item = message.optJSONObject("item")
    val id = item?.optString("uri").orEmpty()
    val changed = item != null && (id != uri || type == "track_changed" && id.isEmpty())
    val details = item?.let(::entry)
    val options = message.optJSONObject("options")
    val status = message.optString("status")
    val loading = if (status.isBlank()) buffering else status == "buffering"
    val running = if (status.isBlank()) playing else status == "playing" || loading
    val duration = item?.optJSONObject("decorations")?.optJSONObject("playback")?.optLong("duration_ms")?.takeIf { it > 0 }
        ?: if (changed) 0L else position.durationMs
    val anchor = message.optJSONObject("position")?.takeIf { it.has("position_ms") }
    val speed = anchor?.optDouble("speed", 1.0)?.toFloat()?.takeIf { it > 0 && it.isFinite() } ?: 1f
    val ms = when {
        anchor != null -> {
            val timestamp = anchor.optLong("timestamp_ms", wallTime)
            val age = if (timestamp > 0) (wallTime - timestamp).coerceIn(0, 86_400_000L) else 0L
            anchor.optLong("position_ms") + if (running && !loading) (age * speed).toLong() else 0L
        }
        changed -> 0L
        else -> position.positionAt(now)
    }.coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
    val reading = PositionReading(ms, ms, duration, speed, now, running && !loading,
            position.jumps + if (changed || type == "position_sync") 1 else 0)
    return copy(
        shuffle = options?.optBoolean("shuffle", shuffle) ?: shuffle,
        repeatMode = when (options?.optString("repeat")) {
            "context" -> Player.REPEAT_MODE_ALL
            "track" -> Player.REPEAT_MODE_ONE
            "off" -> Player.REPEAT_MODE_OFF
            else -> repeatMode
        },
        match = if (changed) null else match,
        paired = true, active = selected, playing = running, buffering = loading,
        uri = if (item != null) id else uri,
        title = details?.title?.takeIf { it.isNotBlank() } ?: if (changed) "" else title,
        artist = details?.artist?.takeIf { it.isNotBlank() } ?: if (changed) "" else artist,
        cover = details?.cover ?: if (changed) null else cover, position = reading,
    )
}

private fun entry(item: JSONObject): ConnectEntry {
    val data = item.optJSONObject("decorations")
    val artists = data?.optJSONArray("creators")
    val names = (0 until (artists?.length() ?: 0)).mapNotNull { index ->
        artists?.optJSONObject(index)?.optJSONObject("entity")?.optJSONObject("decorations")
            ?.optJSONObject("identity")?.optString("name")?.takeIf { it.isNotBlank() }
    }
    val covers = data?.optJSONObject("visual_identity")?.optJSONArray("cover")
    val image = (0 until (covers?.length() ?: 0)).mapNotNull { covers?.optJSONObject(it) }
        .filter { it.optString("url").startsWith("https://") }
        .maxByOrNull {
            when (it.optString("size")) {
                "xlarge" -> 4
                "large" -> 3
                "default" -> 2
                else -> 1
            }
        }
        ?.optString("url")
    return ConnectEntry(data?.optJSONObject("identity")?.optString("name").orEmpty(), names.joinToString(", "), image)
}

/** Soloist exposes context and single-track repeat as two separate switches. */
internal fun ConnectPlayer.modeCommands(action: PlayerSources.Command): List<JSONObject> {
    fun set(name: String, enabled: Boolean) = JSONObject().put("type", "command").put("command", name).put("enabled", enabled)
    return when (action) {
        PlayerSources.Command.SHUFFLE -> listOf(set("set_shuffle", !shuffle))
        PlayerSources.Command.REPEAT -> when (repeatMode) {
            Player.REPEAT_MODE_ALL -> listOf(set("set_repeat_context", false), set("set_repeat_track", true))
            else -> listOf(set("set_repeat_track", false), set("set_repeat_context", repeatMode == Player.REPEAT_MODE_OFF))
        }
        else -> emptyList()
    }
}
