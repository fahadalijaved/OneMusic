package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType
import java.net.URI
import java.net.URLDecoder

/** What an address of YouTube Music or YouTube, shared from another app, leads to. */
sealed interface SharedLink {

    /** A playlist, an album, an artist or a podcast. */
    data class Page(val target: OnlineTarget) : SharedLink

    /** One song or video. */
    data class Song(val videoId: String) : SharedLink

    /** A channel by its [name] ("@someone"): YouTube says whose page that is ([OnlinePages.channel]). */
    data class Channel(val name: String) : SharedLink

    /** Something else there that the app has no page for: the start page, a search, a listener's own mix. */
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
            path.firstOrNull()?.takeIf(NAME::matches)?.let { return Channel(it) }
            return when (path.firstOrNull()) {
                // A song shared out of a playlist names both: the song is what was shared.
                "watch" -> song(asked["v"]) ?: playlist(asked["list"])
                "playlist" -> playlist(asked["list"])
                "browse", "channel" -> path.getOrNull(1)?.takeIf(ID::matches)?.let { OnlineTarget.of(it) }?.takeIf { it.kind != BrowseType.OTHER || it.browseId.startsWith(SHOW) }?.let(::Page)
                // "podcast": one episode of it.
                "shorts", "live", "embed", "podcast" -> song(path.getOrNull(1))
                else -> null
            } ?: Other
        }

        private fun song(id: String?): SharedLink? = id?.takeIf(VIDEO::matches)?.let(::Song)

        /**
         * A mix is made as it plays and has no page of its own: one made from a song names it, and that song is what opens. The mixes YouTube
         * Music's editors keep are playlists like any other.
         */
        private fun playlist(id: String?): SharedLink? {
            val list = id?.takeIf(ID::matches)?.removePrefix("VL") ?: return null
            if (list.startsWith("RD") && !list.startsWith("RDCLAK")) return song(MIX.matchEntire(list)?.groupValues?.get(1))
            return Page(OnlineTarget.of("VL$list"))
        }

        private const val SHORT = "youtu.be"

        /** A podcast's page id starts so. */
        private const val SHOW = "MPSP"
        private val ADDRESS = Regex("""(?<![\w.-])(?:https?://)?(?:[a-z]+\.)*(?:youtube\.com|youtu\.be)/[^\s<>"]*""", RegexOption.IGNORE_CASE)
        private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
        private val ID = Regex("[A-Za-z0-9_-]{2,120}")
        private val NAME = Regex("""@[\p{L}\p{M}\p{N}._·-]{1,100}""")

        /** A song's mix: "RD", for YouTube Music "RDAMVM", then the song. */
        private val MIX = Regex("RD(?:AMVM)?([A-Za-z0-9_-]{11})")
    }
}
