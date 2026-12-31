package com.fahadali.onemusic.engine.scrobble

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.store.SecretStore
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient

/**
 * The listening sites: who the listener is on each, and what goes to them. With listening history paused in Settings nothing is told or
 * kept, as nothing is on the phone.
 */
class Scrobbler(
    private val settings: SettingsStore,
    private val secrets: SecretStore<ScrobbleLogins>,
    private val outbox: ScrobbleOutbox,
    private val http: OkHttpClient,
    val lastFmKeys: LastFm.Keys,
    private val appVersion: String,
    /** What stands where a file names no artist. */
    private val unknownArtist: () -> Set<String> = { emptySet() },
    private val siteOf: (ScrobbleSiteId, ScrobbleLogins.Login) -> ScrobbleSite = { id, login ->
        when (id) {
            ScrobbleSiteId.LASTFM -> LastFm(http, lastFmKeys, login.key)
            ScrobbleSiteId.LISTENBRAINZ -> ListenBrainz(http, login.key, appVersion)
        }
    },
) {
    private val mutable = MutableStateFlow(ScrobbleLogins())

    private val mutableTrouble = MutableStateFlow<Map<ScrobbleSiteId, ScrobbleAnswer>>(emptyMap())

    /**
     * What keeps a site from taking songs, for Settings to say: [ScrobbleAnswer.EMAIL], [ScrobbleAnswer.ON_HOLD], or
     * [ScrobbleAnswer.SIGNED_OUT] when it stopped knowing the login. Gone with the next song it takes.
     */
    val trouble: StateFlow<Map<ScrobbleSiteId, ScrobbleAnswer>> = mutableTrouble.asStateFlow()

    /** Whether the logins have been read. */
    @Volatile
    private var loaded = false

    /** Who the listener is on each site, for Settings; a site that no longer takes the login is signed out of. */
    val logins: StateFlow<ScrobbleLogins> = mutable.asStateFlow()

    suspend fun load(): ScrobbleLogins {
        if (!loaded) {
            mutable.value = secrets.load()
            loaded = true
        }
        return mutable.value
    }

    /** Sites this build can use: Last.fm needs the app's own key. */
    fun offered(site: ScrobbleSiteId): Boolean = site != ScrobbleSiteId.LASTFM || lastFmKeys.present

    private suspend fun signedIn(): List<Pair<ScrobbleSiteId, ScrobbleSite>> {
        val logins = load()
        return ScrobbleSiteId.entries.filter(::offered).mapNotNull { id -> logins.of(id)?.let { id to siteOf(id, it) } }
    }

    private fun paused() = settings[Keys.HISTORY_PAUSED]

    private fun scrobble(song: Song, lengthMs: Long, startedAt: Long) = Scrobble.of(song, lengthMs, startedAt, settings[Keys.SCROBBLE_MAIN_ARTIST], unknownArtist())

    suspend fun playing(song: Song, lengthMs: Long) {
        if (paused()) return
        val now = scrobble(song, lengthMs, 0) ?: return
        for ((id, site) in signedIn()) {
            val login = mutable.value.of(id)
            stands(id, login, site.nowPlaying(now))
        }
    }

    suspend fun heard(song: Song, lengthMs: Long, startedAt: Long) {
        if (paused()) return
        val heard = scrobble(song, lengthMs, startedAt) ?: return
        val sites = signedIn()
        for ((id, _) in sites) outbox.add(id, heard)
        for ((id, site) in sites) send(id, site)
    }

    suspend fun sendWaiting() {
        if (paused()) return
        for ((id, site) in signedIn()) if (outbox.waiting(id) > 0) send(id, site)
    }

    private suspend fun send(id: ScrobbleSiteId, site: ScrobbleSite) {
        val login = mutable.value.of(id)
        stands(id, login, outbox.send(id, site))
    }

    /** How the listener's account stands with a site, by its [answer]. What waits stays, for when the trouble is over. */
    private suspend fun stands(id: ScrobbleSiteId, login: ScrobbleLogins.Login?, answer: ScrobbleAnswer) {
        // An answer to a login that has been changed since says nothing about the one there now.
        if (mutable.value.of(id) != login) return
        when (answer) {
            ScrobbleAnswer.KEPT -> mutableTrouble.update { it - id }
            ScrobbleAnswer.EMAIL, ScrobbleAnswer.ON_HOLD -> mutableTrouble.update { it + (id to answer) }
            ScrobbleAnswer.SIGNED_OUT -> {
                keep(id, null)
                mutableTrouble.update { it + (id to answer) }
            }
            ScrobbleAnswer.LATER, ScrobbleAnswer.REFUSED -> Unit
        }
    }

    /** Tries again with what waits for [site]: the listener has been to put its trouble right. */
    suspend fun retry(site: ScrobbleSiteId) {
        // With nothing to send nobody is asked, and nothing is known.
        if (paused() || outbox.waiting(site) == 0) return
        signedIn().firstOrNull { it.first == site }?.let { send(site, it.second) }
    }

    private suspend fun keep(site: ScrobbleSiteId, login: ScrobbleLogins.Login?) {
        load()
        mutable.value = secrets.update { it.with(site, login) } ?: mutable.value.with(site, login)
    }

    suspend fun signOut(site: ScrobbleSiteId) {
        keep(site, null)
        mutableTrouble.update { it - site }
        outbox.clear(site)
    }

    /** Signs in to ListenBrainz with the listener's own [token]; false when it is nobody's. Throws [IOException] with no connection. */
    suspend fun signInListenBrainz(token: String): Boolean {
        val name = ListenBrainz.nameOf(http, token.trim()) ?: return false
        keep(ScrobbleSiteId.LISTENBRAINZ, ScrobbleLogins.Login(name, token.trim()))
        mutableTrouble.update { it - ScrobbleSiteId.LISTENBRAINZ }
        sendWaiting()
        return true
    }

    /** Last.fm's page to say yes on, and the token that becomes a login after it ([finishLastFm]). */
    suspend fun startLastFm(): Pair<String, String> = LastFm(http, lastFmKeys, null).startSignIn()

    /** The listener is back from Last.fm's page: signed in, or false when they had not said yes. */
    suspend fun finishLastFm(token: String): Boolean {
        val login = LastFm(http, lastFmKeys, null).finishSignIn(token) ?: return false
        keep(ScrobbleSiteId.LASTFM, login)
        mutableTrouble.update { it - ScrobbleSiteId.LASTFM }
        sendWaiting()
        return true
    }

    companion object {
        /** The logins' own encrypted file, under `noBackupFilesDir`. */
        const val SECRETS_FILE = "scrobble_logins.bin"
    }
}
