package com.fahadali.onemusic.engine.account

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Who the YouTube Music page in the sign-in page says it is: [PROBE] runs in the page and returns its `ytcfg` identity, [parse] turns
 * the answer and the page's cookie into a [CapturedSession]. Parsed off the main thread.
 */
object PageSession {

    /**
     * The page's identity as the page itself has it. Returns an object, not a string, so the WebView serialises it once (a probe that
     * stringified its own result would come back encoded twice). A page without `ytcfg` (an error page, a redirect not yet landed)
     * returns null, which is an answer, not an error.
     */
    const val PROBE = """
(function () {
  try {
    if (!window.ytcfg || !window.ytcfg.get) return null;
    var get = function (key) {
      var value = window.ytcfg.get(key);
      return (value === undefined || value === null || value === '') ? null : String(value);
    };
    return {
      loggedIn: String(!!window.ytcfg.get('LOGGED_IN')),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX'),
      visitorData: get('VISITOR_DATA'),
      clientVersion: get('INNERTUBE_CLIENT_VERSION')
    };
  } catch (e) {
    return null;
  }
})()
"""

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The session, or null when the page did not say it is signed in (a capture asked for too early, or a page that is not YouTube
     * Music). A brand channel's page id is the most exact identity the page gives; otherwise its data sync id, normalised.
     */
    fun parse(raw: String?, cookie: String): CapturedSession? {
        val config = raw?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
        val loggedIn = (config["loggedIn"] as? JsonPrimitive)?.contentOrNull == "true"
        if (!loggedIn) return null
        val pageId = config.string("pageId")
        return CapturedSession(
            cookie = cookie,
            pageId = pageId,
            dataSyncId = pageId ?: normalizeDataSyncId(config.string("dataSyncId")),
            authUser = config.string("authUser"),
            visitorData = config.string("visitorData"),
            clientVersion = config.string("clientVersion"),
            loggedIn = true,
        )
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
