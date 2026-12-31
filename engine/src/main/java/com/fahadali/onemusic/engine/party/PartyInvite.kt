package com.fahadali.onemusic.engine.party

/**
 * What one phone passes on so that another can join its session: the code, and the server the session is on. It travels as one link, in a
 * message or as a QR code: `https://server/join/CODE`. The app reads it itself; anything else (the camera app, a browser) opens the
 * server's page of that address, whose button hands the same link to the app as [APP_SCHEME] (server/README.md).
 */
data class PartyInvite(val code: String, val server: String) {

    /** Null when [server] is no address. */
    val link: String? get() = PartySession.address(server)?.let { "http" + it.removePrefix("ws").removeSuffix("/listen") + PATH + code }

    companion object {
        const val APP_SCHEME = "onemusic"
        private const val PATH = "/join/"
        private val CODE = Regex("[A-Z0-9]{4,12}")

        /** The invitation in [text], a link on its own; null when it is something else. */
        fun read(text: String): PartyInvite? {
            val link = text.trim()
            val scheme = link.substringBefore("://", "").lowercase()
            if (scheme !in listOf("https", "http", APP_SCHEME)) return null
            val rest = link.substringAfter("://").substringBefore('#').substringBefore('?').trimEnd('/')
            val at = rest.lastIndexOf(PATH, ignoreCase = true)
            if (at < 1) return null
            val code = rest.substring(at + PATH.length).uppercase()
            if (!CODE.matches(code)) return null
            val server = (if (scheme == "http") "http://" else "") + rest.substring(0, at)
            return PartyInvite(code, server).takeIf { PartySession.address(server) != null }
        }
    }
}
