package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * An album, artist, playlist or folder kept at the top of the YouTube Music tab. [key]: the page it opens, a browse id ([online]) or the
 * library's own key; the rest is what its card says until the page itself is asked.
 */
@Serializable
data class Pin(
    @SerialName("k") val key: String,
    @SerialName("t") val title: String,
    @SerialName("l") val line: String = "",
    @SerialName("a") val art: String? = null,
    @SerialName("o") val online: Boolean = false,
    /** An artist: a round picture. */
    @SerialName("r") val round: Boolean = false,
)

/** The pinned pages, the last one pinned first ([Keys.PINS]); they are part of the backup like any other setting. */
class Pins(private val settings: SettingsStore) {

    val all: Flow<List<Pin>> = settings.flow(Keys.PINS).map(::read)

    fun has(key: String): Boolean = read(settings[Keys.PINS]).any { it.key == key }

    fun add(pin: Pin) {
        settings[Keys.PINS] = (listOf(pin) + read(settings[Keys.PINS]).filter { it.key != pin.key }).take(MAX).map { JSON.encodeToString(Pin.serializer(), it) }
    }

    fun remove(key: String) {
        settings[Keys.PINS] = read(settings[Keys.PINS]).filter { it.key != key }.map { JSON.encodeToString(Pin.serializer(), it) }
    }

    companion object {
        const val MAX = 24
        private val JSON = Json { ignoreUnknownKeys = true }

        /** What cannot be read (a later version's) is left out. */
        internal fun read(stored: List<String>): List<Pin> = stored.mapNotNull { runCatching { JSON.decodeFromString(Pin.serializer(), it) }.getOrNull() }
    }
}
