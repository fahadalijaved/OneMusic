package com.fahadali.onemusic.engine.scrobble

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** ListenBrainz (listenbrainz.org), the open listening history: one call takes everything, with the listener's own user token. */
class ListenBrainz(
    private val http: OkHttpClient,
    private val token: String,
    private val app: String,
    private val site: String = SITE,
) : ScrobbleSite {

    override val batch: Int get() = 50

    override suspend fun nowPlaying(song: Scrobble): ScrobbleAnswer = send(body("playing_now", listOf(song), dated = false))

    override suspend fun submit(songs: List<Scrobble>): ScrobbleAnswer = send(body(if (songs.size == 1) "single" else "import", songs, dated = true))

    internal fun body(kind: String, songs: List<Scrobble>, dated: Boolean): JsonObject = buildJsonObject {
        put("listen_type", kind)
        put("payload", buildJsonArray {
            for (song in songs) add(buildJsonObject {
                // "Playing now" must not say when.
                if (dated) put("listened_at", song.startedAt)
                putJsonObject("track_metadata") {
                    put("artist_name", song.artist)
                    put("track_name", song.title)
                    song.album?.let { put("release_name", it) }
                    putJsonObject("additional_info") {
                        if (song.seconds > 0) put("duration", song.seconds)
                        song.link?.let {
                            put("origin_url", it)
                            put("music_service", "music.youtube.com")
                        }
                        put("media_player", "OneMusic")
                        put("submission_client", "OneMusic")
                        if (app.isNotBlank()) put("submission_client_version", app)
                    }
                }
            })
        })
    }

    private suspend fun send(body: JsonObject): ScrobbleAnswer = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$site/1/submit-listens").header("Authorization", "Token $token")
            .post(body.toString().toRequestBody(JSON_TYPE)).build()
        try {
            http.newCall(request).execute().use { answerOf(it.code, it.body.string()) }
        } catch (_: IOException) {
            ScrobbleAnswer.LATER
        }
    }

    companion object {
        const val SITE = "https://api.listenbrainz.org"

        /** Where the listener finds their token. */
        const val TOKEN_PAGE = "https://listenbrainz.org/settings/"

        /** Where the account's email address is verified, and where to ask about an account on hold. */
        const val ACCOUNT_PAGE = "https://metabrainz.org/profile"
        const val CONTACT_PAGE = "https://metabrainz.org/contact"

        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val JSON = Json { ignoreUnknownKeys = true }

        /**
         * What an answer means. Only one the API itself wrote counts: the site sometimes puts a page of its own in front ("Verifying your
         * browser"), with whatever status, and a song is neither taken nor refused by that. 401 is not only a bad token: the site also
         * says it to a good one whose account may not send songs, and gives the reason in words.
         */
        internal fun answerOf(status: Int, body: String): ScrobbleAnswer {
            val said = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull() ?: return ScrobbleAnswer.LATER
            val error = said["error"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
            return when (status) {
                in 200..299 -> ScrobbleAnswer.KEPT
                401, 403 -> when {
                    "email" in error.lowercase() -> ScrobbleAnswer.EMAIL
                    "paused" in error.lowercase() -> ScrobbleAnswer.ON_HOLD
                    else -> ScrobbleAnswer.SIGNED_OUT
                }
                // Asked too often, or their trouble.
                408, 429, in 500..599 -> ScrobbleAnswer.LATER
                else -> ScrobbleAnswer.REFUSED
            }
        }

        /** What a user token looks like: anything else is not sent (a stray character could not even be). */
        private val TOKEN = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

        /** Whose [token] is; null when it is nobody's. Throws [IOException] when the site cannot be asked. */
        suspend fun nameOf(http: OkHttpClient, token: String, site: String = SITE): String? = withContext(Dispatchers.IO) {
            if (!TOKEN.matches(token)) return@withContext null
            val request = Request.Builder().url("$site/1/validate-token").header("Authorization", "Token $token").build()
            http.newCall(request).execute().use { response ->
                // First whether it is the API that answers, and not a page put in front of it.
                val answer = runCatching { JSON.parseToJsonElement(response.body.string()).jsonObject }.getOrNull() ?: throw IOException("listenbrainz: no answer")
                if (response.code == 401) return@use null
                if (!response.isSuccessful) throw IOException("listenbrainz ${response.code}")
                if (answer["valid"]?.jsonPrimitive?.contentOrNull != "true") null else answer["user_name"]?.jsonPrimitive?.contentOrNull
            }
        }
    }
}
