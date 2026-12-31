package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType
import java.net.URI
import java.net.URLDecoder

/** What an address of YouTube Music or YouTube, shared from another app, leads to. */
sealed interface SharedLink {

    /** A playlist, an album or an artist. */
    data class Page(val target: OnlineTarget) : SharedLink

    /** One song or video. */
    data class Song(val videoId: String) : SharedLink

    /** Something else there that the app has no page for: the start page, a search, a mix, a podcast, a channel's @name. */
    data object Other : SharedLink

    companion object {
        /**
         * The first such address in [text] that can be opened (apps share it with words around it: "Listen to … https://…"), else [Other];
         * null if there is no address of YouTube in it.
         */
        fun of(text: String): SharedLink? {
            val found = ADDRESS.findAll(text).mapNotNull { read(it.value.trimEnd('.', ',', ')', '>', '"', '\'', '!')) }.toList()
            return found.firstOrNull { it != Other } ?: found.firstOrNull()
        }

        private fun read(address: String): SharedLink? {
            val uri = runCatching { URI(if ("://" in address) address else "https://$address") }.getOrNull() ?: return null
            val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
            val path = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            val asked = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
                val (name, value) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                name to runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
            }.toMap()
            if (host == SHORT) return song(path.firstOrNull()) ?: Other
            if (host != "youtube.com" && host != "music.youtube.com") return null
            return when (path.firstOrNull()) {
                // A song shared out of a playlist names both: the song is what was shared.
                "watch" -> song(asked["v"]) ?: playlist(asked["list"])
                "playlist" -> playlist(asked["list"])
                "browse", "channel" -> path.getOrNull(1)?.takeIf(ID::matches)?.let { OnlineTarget.of(it) }?.takeIf { it.kind != BrowseType.OTHER }?.let(::Page)
                "shorts", "live", "embed" -> song(path.getOrNull(1))
                else -> null
            } ?: Other
        }

        private fun song(id: String?): SharedLink? = id?.takeIf(VIDEO::matches)?.let(::Song)

        /** A mix made as it plays ("RD" with a song's id after it) has no page of its own; the mixes YouTube Music's editors keep have one. */
        private fun playlist(id: String?): SharedLink? =
            id?.takeIf { ID.matches(it) && (!it.startsWith("RD") || it.startsWith("RDCLAK")) }?.let { Page(OnlineTarget.of("VL" + it.removePrefix("VL"))) }

        private const val SHORT = "youtu.be"
        private val ADDRESS = Regex("""(?<![\w.-])(?:https?://)?(?:[a-z]+\.)*(?:youtube\.com|youtu\.be)/[^\s<>"]*""", RegexOption.IGNORE_CASE)
        private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
        private val ID = Regex("[A-Za-z0-9_-]{2,120}")
    }
}
