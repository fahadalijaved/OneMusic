package com.fahadali.onemusic.engine.net

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** A request refused because Offline mode is on: nothing leaves the phone, whatever asked. */
class OfflineModeException : IOException("Offline mode is on")

/**
 * Refuses every request while [offlineMode] says so, before it reaches the network. Installed in the shared client ([Http]), so the
 * pages, playback, read-ahead, downloads and artwork all stop at once when Offline mode is turned on, and nothing has to check for
 * itself.
 */
class OfflineModeInterceptor(private val offlineMode: () -> Boolean) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (offlineMode()) throw OfflineModeException()
        return chain.proceed(chain.request())
    }
}
