package com.fahadali.onemusic.engine.youtube.stream

import com.fahadali.onemusic.engine.net.MonotonicClock
import com.fahadali.onemusic.engine.net.EngineConfig
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.PoTokenResult
import com.fahadali.onemusic.engine.youtube.potoken.PoTokenGenerator
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities

import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeLocale
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.stream.readBounded
import com.fahadali.onemusic.engine.youtube.innertube.Innertube
import com.fahadali.onemusic.engine.youtube.model.MusicVideoType
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** YouTube stream extraction through InnerTubeX's live-benchmarked client catalog and cipher tiers. */
object InnerTubeXResolver {

    private const val TAG = "OM/Stream"

    /** A stream InnerTubeX found, and the identity its media fetch has to wear. */
    class Extracted(
        val videoId: String,
        val url: String,
        val kbps: Int,
        val mimeType: String,
        val loudnessDb: Double?,
        val clientName: String,
        /** InnerTubeX's catalog id for the exact client variant; what exclusions key on. */
        val profileId: String,
        val headers: Map<String, String>,
    )

    /** Where the remote player config is remembered between runs: [PlayerConfigStore]. */
    interface ConfigStore {
        fun getString(key: String): String?
        fun getLong(key: String): Long?
        fun putString(key: String, value: String)
        fun putLong(key: String, value: Long)
    }

    /** Whether InnerTubeX's DEBUG lines reach the track log — the phone's debug builds. Kept in [EngineConfig]. */
    val debugLogging: Boolean get() = EngineConfig.debugLogging

    private var prefs: ConfigStore? = null
    private var poTokens: TokenProvider? = null
    private var playerDir: File? = null
    private var warmup: Job? = null

    /**
     * Called once, off the main thread, after the first frame (never from `Application.onCreate`).
     *
     * @param noBackupDir the app's `noBackupFilesDir`: the preprocessed player scripts are kept in its `player_scripts` folder.
     * @param poTokenProvider the platform's BotGuard minter — the phone's
     *   WebView one. Null where there is none, which leaves the clients that
     *   need a PoToken out of the catalog.
     */
    fun init(noBackupDir: File, store: ConfigStore, poTokenProvider: TokenProvider?) {
        prefs = store
        poTokens = poTokenProvider
        val dir = File(noBackupDir, PLAYER_SCRIPTS_DIR)
        playerDir = dir
        scope.launch {
            dir.mkdirs()
            cipherService.setPreprocessedPlayerCache(::readPlayer, ::writePlayer)
            warm(WARM_DELAY_MS)
        }
    }

    /** [init] for the app, which does not see InnerTubeX's types: the BotGuard page is the platform's [poTokens] generator. */
    fun initWith(noBackupDir: File, store: ConfigStore, poTokens: PoTokenGenerator?) =
        init(noBackupDir, store, poTokens?.asTokenProvider())

    /**
     * Pays the cold costs before a track needs them: the player config, the EJS
     * solver (8.7s in QuickJS when zemer-cipher lacks the player's hash), and the
     * BotGuard WebView behind WEB_REMIX's PoToken. Measured cold, those put an
     * age-restricted track 15-20s from first audio when paid on the play path.
     */
    private fun warm(delayMs: Long) {
        warmup?.cancel()
        warmup = scope.launch {
            delay(delayMs)
            val start = MonotonicClock.nowMs()
            runCatching {
                innerTube.cookie = Innertube.cookie
                innerTube.visitorData = Innertube.ensureVisitorData()
                innerTube.locale = YouTubeLocale(gl = Innertube.currentRegion, hl = Innertube.currentLanguage)
                extractor.prewarm()
            }.onFailure { if (it is CancellationException) throw it }
                .onFailure { TrackLog.w(TAG, "InnerTubeX warm-up failed: ${it.message}") }
                .onSuccess { TrackLog.d(TAG, "InnerTubeX warmed in ${MonotonicClock.nowMs() - start}ms") }
        }
    }

    /**
     * EJS preprocessed players, kept across processes. Solving a player from
     * scratch is the 8.7s step; a preprocessed one is reused per player version,
     * so only the first launch after YouTube rotates its player pays it.
     */
    private suspend fun readPlayer(key: String): String? = withContext(Dispatchers.IO) {
        playerDir?.let { File(it, key) }?.takeIf { it.isFile }?.readText()
    }

    private suspend fun writePlayer(key: String, value: String?) = withContext(Dispatchers.IO) {
        val dir = playerDir ?: return@withContext
        val file = File(dir, key)
        if (value == null) {
            file.delete()
            return@withContext
        }
        val tmp = File(dir, "$key.tmp")
        tmp.writeText(value)
        tmp.renameTo(file)
        // Players rotate every few days; only the newest are worth their megabytes.
        dir.listFiles()?.filter { !it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }
            ?.drop(KEPT_PLAYERS)?.forEach { it.delete() }
    }

    /** The installed PoToken provider, or one that can mint nothing when there is not one. */
    private val tokenProvider = object : TokenProvider {
        override val capabilities: TokenProviderCapabilities
            get() = poTokens?.capabilities ?: TokenProviderCapabilities(providers = emptySet(), usesWebView = false)

        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? =
            poTokens?.getPoToken(videoId, visitorData, cookie)

        override suspend fun close() {
            poTokens?.close()
        }
    }

    /**
     * The shared transport, plus [configGuard] for the remote player config, which comes from another project's repository: it is
     * size-capped and must be a JSON object holding a `players` object, or the fetch counts as failed and the cached or bundled
     * config stays in use.
     */
    private val http = HttpClient(OkHttp) {
        engine { preconfigured = Http.client.newBuilder().addInterceptor(configGuard).build() }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }

    private val logger = InnerTubeLogger { event ->
        if (event.level == InnerTubeLogLevel.DEBUG && !debugLogging) return@InnerTubeLogger
        val details = if (event.details.isEmpty()) "" else event.details.entries.joinToString(prefix = " [", postfix = "]") { "${it.key}=${it.value}" }
        val line = "ITX ${event.tag}: ${event.message}$details"
        if (event.level == InnerTubeLogLevel.INFO || event.level == InnerTubeLogLevel.DEBUG) TrackLog.d(TAG, line) else TrackLog.w(TAG, line)
    }

    private val configGuard: Interceptor get() = Interceptor { chain ->
        val request = chain.request()
        if (Http.isYouTubeHost(request.url.host)) return@Interceptor chain.proceed(request)
        // Not YouTube's: OneMusic's own agent, in place of the library's.
        val response = chain.proceed(request.newBuilder().header("User-Agent", Http.userAgent).build())
        if (request.url.toString() != PLAYER_CONFIG_URL || response.code != 200) return@Interceptor response
        val body = response.body
        val bytes = runCatching { body.byteStream().use { readBounded(it, PlayerConfigStore.MAX_JSON_BYTES.toLong()) } }
            .getOrNull()
        val text = bytes?.toString(Charsets.UTF_8)
        if (text == null || !PlayerConfigStore.acceptable(text)) {
            TrackLog.w(TAG, "remote player config refused (${bytes?.size ?: "over ${PlayerConfigStore.MAX_JSON_BYTES}"} bytes); keeping the cached one")
            return@Interceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(502).message("Refused")
                .body(ByteArray(0).toResponseBody(null)).build()
        }
        response.newBuilder().body(bytes.toResponseBody(body.contentType())).build()
    }

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString(PlayerConfigStore.KEY_JSON).orEmpty()
            set(value) { prefs?.putString(PlayerConfigStore.KEY_JSON, value) }
        override var cachedAtMs: Long
            get() = prefs?.getLong(PlayerConfigStore.KEY_CACHED_AT) ?: 0L
            set(value) { prefs?.putLong(PlayerConfigStore.KEY_CACHED_AT, value) }
        override var cachedSourceUrl: String
            get() = prefs?.getString(PlayerConfigStore.KEY_SOURCE_URL).orEmpty()
            set(value) { prefs?.putString(PlayerConfigStore.KEY_SOURCE_URL, value) }
        override var cachedEtag: String
            get() = prefs?.getString(PlayerConfigStore.KEY_ETAG).orEmpty()
            set(value) { prefs?.putString(PlayerConfigStore.KEY_ETAG, value) }
    }

    private val innerTube = InnerTube(http, logger = logger)
    private val remoteStore = RemotePlayerConfigStore(http, repository, logger)
    private val cipherService = YouTubeCipherService(http, remoteStore, logger)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(http, innerTube, remoteStore, logger),
        cipherService = cipherService,
        innerTube = innerTube,
        tokenProvider = tokenProvider,
        logger = logger,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What each minted URL was, so its fetch can be dressed and its refusal attributed. */
    private val minted = ConcurrentHashMap<String, Extracted>()

    /** The client that handed over the last song's sound ([Extracted.profileId]): it answers here and now. Null before the first. */
    @Volatile var soundsClient: String? = null
        private set

    /** Clients refused a track mid-playback, by videoId, and until when. */
    private val excluded = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    /**
     * InnerTubeX picks one format per ask and has no bitrate ceiling of its own:
     * [maxKbps] only chooses between its smallest and best rungs, and
     * [requireM4a] asks for its best AAC-in-MP4.
     *
     * [uploaded] says [videoId] is one of the signed-in user's own uploads. That
     * changes which clients InnerTubeX will use — authenticated ones only, login
     * cookies first, no embedded fallback — see [UploadedTracks].
     *
     * [premium] says the signed-in account has YouTube Premium. For an Opus ask
     * it sends InnerTubeX down the route age-restricted tracks already take:
     * the signed-in clients first, instead of the anonymous direct ask that
     * answers everything else. Only a signed-in client is offered Premium's
     * ~256kbps Opus (itag 774); the anonymous one tops out at itag 251. The
     * ask is then [AudioQuality.HIGH] — highest bitrate wins — since AUTO's
     * scoring would happily settle for 251. Signed out, InnerTubeX ignores it.
     *
     * @return a stream for [videoId], or null when every client InnerTubeX would
     *   try is refused or [skipClients] has ruled it out.
     * @throws com.metrolist.innertubex.extraction.StreamResolveException with a
     *   reason when InnerTubeX exhausted its catalog.
     */
    suspend fun extract(
        videoId: String,
        maxKbps: Int,
        skipClients: Set<String> = emptySet(),
        requireM4a: Boolean = false,
        uploaded: Boolean = false,
        premium: Boolean = false,
    ): Extracted? {
        innerTube.cookie = Innertube.cookie
        innerTube.visitorData = Innertube.ensureVisitorData()
        innerTube.locale = YouTubeLocale(gl = Innertube.currentRegion, hl = Innertube.currentLanguage)
        // Premium's rung is ~256kbps; a ceiling under that couldn't keep it.
        val premiumOpus = premium && !requireM4a && maxKbps >= PREMIUM_OPUS_KBPS
        val stream = extractor.extract(
            videoId = videoId,
            hints = ContentHints(isUploaded = true.takeIf { uploaded })
                .withPremium(premiumOpus)
                .withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
            excludedClients = excludedFor(videoId) + skipClients,
            audioQuality = when {
                requireM4a -> AudioQuality.MP4
                maxKbps <= LOW_KBPS -> AudioQuality.LOW
                premiumOpus -> AudioQuality.HIGH
                else -> AudioQuality.AUTO
            },
            clientPlaybackNonce = generateClientPlaybackNonce(),
        ) ?: return null
        check(stream.sabrBootstrap == null) { "SABR is not supported by this playback engine" }
        noteType(videoId, stream.mediaMetadata?.musicVideoType)
        val mime = stream.mimeType.orEmpty()
        val extracted = Extracted(
            videoId = videoId,
            url = stream.audioUrl,
            kbps = (stream.bitrate ?: 0) / 1000,
            mimeType = if (stream.codecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.codecs}\"",
            loudnessDb = stream.loudnessDb,
            clientName = stream.clientName,
            profileId = stream.profileId,
            headers = stream.headers,
        )
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[extracted.url] = extracted
        soundsClient = extracted.profileId
        return extracted
    }

    /** A music video's picture: a video-only stream, and the identity its fetch has to wear. */
    class VideoStream(
        val videoId: String,
        val url: String,
        val width: Int,
        val height: Int,
        val mimeType: String,
        val headers: Map<String, String>,
        /** Every height this video is offered at, largest first — what a quality picker lists. */
        val heights: List<Int>,
        /** InnerTubeX's catalog id for the client that minted [url]; what a refusal skips. */
        val profileId: String,
    ) {
        val aspect: Float get() = if (height > 0) width.toFloat() / height else 0f
    }

    /**
     * The picture for [videoId], at most [maxHeight] tall, for the player to
     * show over its own audio — as the web player's videoDeck does. The audio
     * this resolves alongside is ignored: the main player already has its own.
     *
     * [ageRestricted] matters more for video than for audio: asked for video,
     * InnerTubeX ranks the TV, VR and iOS clients first and WEB_REMIX last, and
     * several of those front-runners can't serve an age-gated video at all, so
     * the request budget goes on `LOGIN_REQUIRED`s. Saying so drops them, puts
     * the signed-in clients first and retries a refused one with a fresh PoToken.
     *
     * @param client the one client to ask ([soundsClient]); null lets InnerTubeX go through its own order, which can take half a
     *   minute when the first ones do not answer (eight seconds each).
     * @param skipClients profiles refused for this picture already.
     * @return null when InnerTubeX found no video-only stream, which for a
     *   catalogue track (a still image as its "video") is the normal answer.
     * @throws com.metrolist.innertubex.extraction.StreamResolveException with
     *   [AGE_RESTRICTED][com.metrolist.innertubex.extraction.StreamResolveException.Reason.AGE_RESTRICTED]
     *   when every client asked was turned away by the age gate.
     */
    suspend fun extractVideo(
        videoId: String,
        maxHeight: Int,
        skipClients: Set<String> = emptySet(),
        ageRestricted: Boolean = false,
        client: String? = null,
    ): VideoStream? {
        innerTube.cookie = Innertube.cookie
        innerTube.visitorData = Innertube.ensureVisitorData()
        innerTube.locale = YouTubeLocale(gl = Innertube.currentRegion, hl = Innertube.currentLanguage)
        val stream = extractor.extract(
            videoId = videoId,
            hints = ContentHints(
                isAgeRestricted = true.takeIf { ageRestricted },
                wantVideo = true,
                playbackClientOverrideId = client,
                maxVideoHeight = maxHeight,
            ).withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
            excludedClients = excludedFor(videoId) + skipClients,
            audioQuality = AudioQuality.LOW,
            clientPlaybackNonce = generateClientPlaybackNonce(),
        ) ?: return null
        noteType(videoId, stream.mediaMetadata?.musicVideoType)
        // A live broadcast's video-only URL is a window that ends in seconds,
        // like its audio one; no picture beats a frozen one.
        val url = stream.videoUrl?.takeUnless(StreamResolver::isLiveUrl) ?: return null
        val width = stream.videoWidth ?: 0
        val height = stream.videoHeight ?: 0
        val mime = stream.videoMimeType.orEmpty()
        TrackLog.d(
            TAG,
            "video: ${width}x$height $mime ${stream.videoCodecs.orEmpty()} via ${stream.profileId}" +
                if (ageRestricted) " (age-restricted)" else "",
            about = videoId,
        )
        return VideoStream(
            videoId = videoId,
            url = url,
            width = width,
            height = height,
            mimeType = mime,
            headers = stream.headers,
            heights = (stream.availableVideoHeights.orEmpty() + height)
                .filter { it > 0 }
                .distinct()
                .sortedDescending(),
            profileId = stream.profileId,
        )
    }

    /**
     * A picture's URL was refused mid-playback: the same signal [onRefused]
     * acts on for audio, minus the exclusion — the picture keeps its own, so a
     * video-only refusal doesn't bench a client the audio is fine on.
     */
    fun onVideoRefused() {
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
    }

    private val _sessionGeneration = MutableStateFlow(0)

    /**
     * Bumped on every sign-in and sign-out, so what's remembered against the
     * old session elsewhere (the picture's "no video here" verdicts) can tell
     * it is stale.
     */
    val sessionGeneration: StateFlow<Int> = _sessionGeneration.asStateFlow()

    /** What each track's `player` response said it is (`videoDetails.musicVideoType`), by videoId. */
    private val videoTypes = ConcurrentHashMap<String, MusicVideoType>()

    /**
     * What [videoId]'s `player` response said it is ([MusicVideoType]: a song, an official video, an upload…), once a stream of it
     * has been asked for in this process; null before that, or when the response did not say.
     */
    fun videoTypeOf(videoId: String): MusicVideoType? = videoTypes[videoId]

    private fun noteType(videoId: String, wire: String?) {
        val type = MusicVideoType.of(wire) ?: return
        if (videoTypes.size >= MAX_TYPES) videoTypes.clear()
        videoTypes[videoId] = type
    }

    /** Headers the media fetch for [url] must carry, when InnerTubeX minted it. */
    fun headersFor(url: String): Map<String, String>? = minted[url]?.headers

    /**
     * Records that googlevideo refused [url] mid-playback.
     *
     * @return the videoId it was minted for, or null when InnerTubeX did not mint it.
     */
    fun onRefused(url: String): String? {
        val refused = minted.remove(url) ?: return null
        exclude(refused.videoId, refused.profileId)
        // A refused ciphered URL is the signal the remote cipher config may be stale; it has its own cooldown.
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
        return refused.videoId
    }

    fun exclude(videoId: String, profileId: String) {
        TrackLog.w(TAG, "InnerTubeX: $profileId refused $videoId; skipping it for this track", about = videoId)
        excluded.getOrPut(videoId) { ConcurrentHashMap() }[profileId] = MonotonicClock.nowMs() + EXCLUDE_MS
    }

    fun onSessionChanged() {
        excluded.clear()
        minted.clear()
        // A new cookie or visitor means a new player config and PoToken binding.
        if (prefs != null) warm(0)
        _sessionGeneration.update { it + 1 }
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = MonotonicClock.nowMs()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    /**
     * Signature and n-parameter solving data for YouTube's current players, kept up to date between library releases by
     * another project (owner decision: kept, size-capped and checked, see [configGuard]). Fetched with its ETag and cached in
     * [PlayerConfigStore]; the library's bundled config is the fallback.
     */
    internal const val PLAYER_CONFIG_URL =
        "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    private const val PLAYER_SCRIPTS_DIR = "player_scripts"
    private const val LOW_KBPS = 64
    /** Itag 774, Premium's Opus rung. */
    private const val PREMIUM_OPUS_KBPS = 256
    private const val EXCLUDE_MS = 10 * 60 * 1000L
    private const val MAX_REMEMBERED = 64
    private const val MAX_TYPES = 512
    /** Off the cold-start path; the first tap on a track is rarely sooner. */
    private const val WARM_DELAY_MS = 2_000L
    private const val KEPT_PLAYERS = 3
}
