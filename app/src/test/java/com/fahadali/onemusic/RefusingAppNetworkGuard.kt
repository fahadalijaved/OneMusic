package com.fahadali.onemusic

import com.fahadali.onemusic.engine.net.NetworkGuard
import okhttp3.Interceptor
import java.io.IOException

/**
 * Registered for every app unit test (src/test/resources/META-INF/services): the engine's shared client refuses every request, so the
 * YouTube start-up the screens trigger (InnerTubeX's warm-up, the account's scope) can never reach the network from a test.
 */
class RefusingAppNetworkGuard : NetworkGuard {
    override fun interceptor(): Interceptor = Interceptor { chain ->
        throw IOException("network refused in tests: ${chain.request().url.host}")
    }
}
