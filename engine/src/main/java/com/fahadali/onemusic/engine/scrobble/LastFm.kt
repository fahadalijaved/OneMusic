package com.fahadali.onemusic.engine.scrobble

import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Last.fm. The app is known by its [Keys]; the listener signs in on Last.fm's own page and OneMusic gets a session that only scrobbles
 * ([startSignIn], [finishSignIn]): it never sees the password.
 */
class LastFm(private val http: OkHttpClient, private val keys: Keys, private val session: String?, private val site: String = SITE) : ScrobbleSite {

    /** The app's own key and secret, from last.fm/api/account/create; built in, never written in the source. */
    data class Keys(val key: String, val secret: String) {
        val present: Boolean get() = key.isNotBlank() && secret.isNotBlank()

        override fun toString() = "Keys($present)"
    }

    /** What the site said: [error] its own number (0: none), or [LOST] with no answer. */
    internal class Reply(val error: Int, val body: JsonObject?)

    override val batch: Int get() = 50

    override suspend fun nowPlaying(song: Scrobble): ScrobbleAnswer {
        val session = session ?: return ScrobbleAnswer.SIGNED_OUT
        return answerOf(call("track.updateNowPlaying", fields(song, "") + ("sk" to session)).error)
    }

    override suspend fun submit(songs: List<Scrobble>): ScrobbleAnswer {
        val session = session ?: return ScrobbleAnswer.SIGNED_OUT
        val fields = songs.flatMapIndexed { i, song -> (fields(song, "[$i]") + ("timestamp[$i]" to song.startedAt.toString())).toList() }.toMap()
        return answerOf(call("track.scrobble", fields + ("sk" to session)).error)
    }

    private fun fields(song: Scrobble, at: String): Map<String, String> = buildMap {
        put("artist$at", song.artist)
        put("track$at", song.title)
        song.album?.let { put("album$at", it) }
        if (song.seconds > 0) put("duration$at", song.seconds.toString())
    }

    /** A token to sign in with, and the page to open for it. Throws [IOException] when the site cannot be asked. */
    suspend fun startSignIn(): Pair<String, String> {
        val reply = call("auth.getToken", emptyMap())
        val token = runCatching { reply.body?.get("token")?.jsonPrimitive?.content }.getOrNull() ?: throw IOException("last.fm ${reply.error}")
        return token to "https://www.last.fm/api/auth/?api_key=${keys.key}&token=$token"
    }

    /** The listener's login, once they have said yes to [token] on the page; null while they have not. */
    suspend fun finishSignIn(token: String): ScrobbleLogins.Login? {
        val reply = call("auth.getSession", mapOf("token" to token))
        if (reply.error == LOST) throw IOException("last.fm")
        val session = runCatching { reply.body?.get("session")?.jsonObject }.getOrNull() ?: return null
        val name = session["name"]?.jsonPrimitive?.content ?: return null
        return session["key"]?.jsonPrimitive?.content?.let { ScrobbleLogins.Login(name, it) }
    }

    private suspend fun call(method: String, fields: Map<String, String>): Reply = withContext(Dispatchers.IO) {
        val signed = fields + mapOf("method" to method, "api_key" to keys.key)
        val form = FormBody.Builder().apply {
            signed.forEach { (name, value) -> add(name, value) }
            add("api_sig", signature(signed, keys.secret))
            add("format", "json")
        }.build()
        try {
            http.newCall(Request.Builder().url(site).post(form).build()).execute().use { response ->
                val body = runCatching { JSON.parseToJsonElement(response.body.string()).jsonObject }.getOrNull()
                val error = body?.get("error")?.jsonPrimitive?.intOrNull
                Reply(error ?: if (response.isSuccessful && body != null) 0 else LOST, body)
            }
        } catch (_: IOException) {
            Reply(LOST, null)
        }
    }

    companion object {
        const val SITE = "https://ws.audioscrobbler.com/2.0/"
        internal const val LOST = -1
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Last.fm's signature of a call: its fields by name, run together with the app's secret, as an MD5. */
        internal fun signature(fields: Map<String, String>, secret: String): String {
            val text = fields.toSortedMap().entries.joinToString("") { it.key + it.value } + secret
            return MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        }

        internal fun answerOf(error: Int): ScrobbleAnswer = when (error) {
            0 -> ScrobbleAnswer.KEPT
            // The session is no good, or the listener took the app off their account.
            4, 9, 14 -> ScrobbleAnswer.SIGNED_OUT
            // No answer, "try again", the site offline or busy, or the app's key held back.
            LOST, 8, 11, 16, 26, 29 -> ScrobbleAnswer.LATER
            else -> ScrobbleAnswer.REFUSED
        }
    }
}
