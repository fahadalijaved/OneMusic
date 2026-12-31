package com.fahadali.onemusic.engine.net

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.ServiceLoader
import java.util.concurrent.TimeUnit

/**
 * One shared OkHttp transport for the whole app.
 *
 * Sharing matters: googlevideo binds a stream URL to the connection context of the `player` request that minted it. If the
 * innertube client and the player used separate HTTP stacks they could resolve to different addresses (IPv4 against IPv6) and the
 * media fetch would come back 403. One transport keeps DNS, address family and connection pooling identical for both.
 *
 * That sharing has a cost the defaults don't budget for. Every request the app makes funnels through here: the innertube calls,
 * NewPipe's signature and `next` fetches, the player's ranged stream reads, the cache's read-ahead and every resolver probe. OkHttp's
 * stock [Dispatcher] allows only 5 requests in flight to one host, and a track streaming while the next one is read ahead is two or
 * three of those already, so a resolve running alongside them would queue invisibly. The limits are sized well past anything the app
 * drives at once, so the queue is never the reason a request was slow.
 *
 * User agents: requests to YouTube and Google hosts keep exactly the agent their caller set (the innertube and stream clients set
 * per-client agents, which YouTube checks) or OkHttp's own. Only requests to other hosts that set none get OneMusic's
 * `OneMusic/<version>` ([appVersion]).
 */
object Http {

    /** The app's version name, for the `OneMusic/<version>` agent on non-YouTube requests. Kept in [EngineConfig]. */
    var appVersion: String
        get() = EngineConfig.appVersion
        set(value) {
            EngineConfig.appVersion = value
        }

    /** The agent OneMusic names itself with to hosts that are not YouTube's or Google's. */
    val userAgent: String get() = appVersion.takeIf { it.isNotBlank() }?.let { "OneMusic/$it" } ?: "OneMusic"

    private val agentInterceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.header("User-Agent") != null || isYouTubeHost(request.url.host)) {
            chain.proceed(request)
        } else {
            chain.proceed(request.newBuilder().header("User-Agent", userAgent).build())
        }
    }

    /**
     * Whether Offline mode is on: every request then fails at once with [OfflineModeException], before it leaves. Set by the app
     * (from its setting); read on whichever thread sends a request.
     */
    @Volatile
    var offlineMode: () -> Boolean = { false }

    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .apply { guards().forEach { addInterceptor(it) } }
        .addInterceptor(OfflineModeInterceptor { offlineMode() })
        .addInterceptor(agentInterceptor)
        .build()

    /** The shared client. Derive variants (other timeouts) with `newBuilder()`, which keeps the pool and dispatcher. */
    val client: OkHttpClient = baseClient

    /**
     * Whether [host] is YouTube's or Google's: the innertube API, googlevideo streams, the sign-in pages, artwork. Requests there keep
     * the agent they were given.
     */
    fun isYouTubeHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return YOUTUBE_DOMAINS.any { h == it || h.endsWith(".$it") }
    }

    private val YOUTUBE_DOMAINS = listOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com", "ytimg.com", "ggpht.com",
        "googleapis.com", "googleusercontent.com", "google.com", "gstatic.com",
    )

    /**
     * Interceptors that sit in front of every request, found on the class path ([NetworkGuard]). Production builds carry none; the
     * engine's unit tests register one that refuses every request off this machine, so no test can reach the network.
     */
    private fun guards(): List<Interceptor> =
        runCatching { ServiceLoader.load(NetworkGuard::class.java, NetworkGuard::class.java.classLoader).map { it.interceptor() } }
            .getOrDefault(emptyList())
}

/** A gate in front of every request [Http] sends. Registered as a service (META-INF/services); used by tests only. */
interface NetworkGuard {
    fun interceptor(): Interceptor
}
