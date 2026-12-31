package com.fahadali.onemusic.engine.net

import okhttp3.Interceptor
import java.io.IOException

/**
 * Registered for every engine unit test (src/test/resources/META-INF/services): [Http] refuses any request to a host that is not this
 * machine, so no test can reach YouTube or anything else. Tests serve recorded answers from a local MockWebServer instead.
 */
class RefusingNetworkGuard : NetworkGuard {
    override fun interceptor(): Interceptor = Interceptor { chain ->
        val host = chain.request().url.host
        if (host !in LOCAL_HOSTS) throw IOException("network refused in tests: $host")
        chain.proceed(chain.request())
    }

    private companion object {
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]", "0:0:0:0:0:0:0:1")
    }
}
