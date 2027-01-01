package com.fahadali.onemusic.engine.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** A version of the app that is newer than the one that runs. [sha256]: of its file, in hexadecimal, when GitHub names it. */
data class AppUpdate(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

/**
 * The app's releases on GitHub: whether there is a newer one ([look]), its file ([fetch]), and what is new in one ([notesOf]). Nothing about
 * the listener or the phone is sent: it is the same request for everybody with that version. Alphas are GitHub's pre-releases: they are
 * looked at only while [tests] says so.
 */
class AppUpdates(
    private val http: OkHttpClient,
    private val current: String,
    private val site: String = SITE,
    private val files: String = FILES,
    private val tests: () -> Boolean = { false },
) {

    sealed interface Answer {
        /** This is the newest, or there is no release yet. */
        data object Newest : Answer
        data class Newer(val update: AppUpdate) : Answer

        /** GitHub could not be asked. */
        data object Unknown : Answer
    }

    @Serializable
    private class Release(
        @SerialName("tag_name") val tag: String,
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private class Asset(val name: String, @SerialName("browser_download_url") val url: String, val size: Long = 0L, val digest: String? = null)

    suspend fun look(): Answer = withContext(Dispatchers.IO) {
        val tests = tests()
        val which = if (tests) "releases?per_page=$RECENT" else "releases/latest"
        val request = Request.Builder().url("$site/repos/$REPO/$which").header("Accept", "application/vnd.github+json").build()
        try {
            http.newCall(request).execute().use { response ->
                when {
                    response.code == NOT_FOUND -> Answer.Newest
                    !response.isSuccessful -> Answer.Unknown
                    tests -> newestOf(JSON.decodeFromString(ListSerializer(Release.serializer()), response.body.string()).mapNotNull(::updateOf))
                    else -> newestOf(listOfNotNull(JSON.decodeFromString(Release.serializer(), response.body.string()).takeUnless { it.prerelease }?.let(::updateOf)))
                }
            }
        } catch (_: IOException) {
            Answer.Unknown
        } catch (_: IllegalArgumentException) {
            // Not what GitHub answers: a network that wants a sign-in first, say.
            Answer.Unknown
        }
    }

    /** What the release of [version] says is new in it: empty if there is no such release (a test version) or it says nothing, null if GitHub could not be asked. */
    suspend fun notesOf(version: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$site/repos/$REPO/releases/tags/v$version").header("Accept", "application/vnd.github+json").build()
        try {
            http.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> JSON.decodeFromString(Release.serializer(), response.body.string()).body.orEmpty().trim()
                    response.code == NOT_FOUND -> ""
                    else -> null
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun newestOf(updates: List<AppUpdate>): Answer =
        updates.reduceOrNull { one, other -> if (isNewer(other.version, one.version)) other else one }?.let(Answer::Newer) ?: Answer.Newest

    /** What [release] offers somebody with [current]; null if that is nothing newer. */
    private fun updateOf(release: Release): AppUpdate? {
        val version = release.tag.trimStart('v', 'V')
        if (release.draft || !isNewer(version, current)) return null
        // Only a file of the project's own releases; a release still without one is not there yet.
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith(files) } ?: return null
        val sum = apk.digest?.substringAfter("sha256:", "")?.lowercase()?.takeIf { SUM.matches(it) }
        return AppUpdate(version, release.body.orEmpty().trim(), apk.url, apk.size, sum)
    }

    /**
     * The file of [update] into [to]; [progress] hears how much of it is there (0 to 1). Whether it came whole and is the file GitHub names:
     * otherwise nothing is left of it.
     */
    suspend fun fetch(update: AppUpdate, to: File, progress: (Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val part = File(to.path + ".part")
        try {
            if (load(update, part, progress) && part.renameTo(to)) return@withContext true
        } catch (_: IOException) {
            // Lost on the way: as one that is not whole.
        } finally {
            part.delete()
        }
        false
    }

    private suspend fun load(update: AppUpdate, part: File, progress: (Float) -> Unit): Boolean =
        http.newCall(Request.Builder().url(update.url).build()).execute().use { response ->
            if (!response.isSuccessful) return@use false
            val total = response.body.contentLength().takeIf { it > 0 } ?: update.size
            val sum = MessageDigest.getInstance("SHA-256")
            var got = 0L
            response.body.byteStream().use { from ->
                part.outputStream().use { into ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = from.read(buffer)
                        if (n < 0) break
                        into.write(buffer, 0, n)
                        sum.update(buffer, 0, n)
                        got += n
                        if (total > 0) progress((got.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
            (update.size <= 0 || got == update.size) && (update.sha256 == null || hex(sum.digest()) == update.sha256)
        }

    companion object {
        const val REPO = "fahadalijaved/OneMusic"
        const val SITE = "https://api.github.com"
        const val FILES = "https://github.com/$REPO/releases/download/"
        private const val NOT_FOUND = 404

        /** How many of the last releases a tester's look goes through. */
        private const val RECENT = 10
        private const val BUFFER = 64 * 1024
        private val SUM = Regex("[0-9a-f]{64}")
        private val ALPHA = Regex("""\d-alpha(\d{1,3})\.(\d)""", RegexOption.IGNORE_CASE)
        private val BETA = Regex("""\d-beta\.?(\d{0,3})""", RegexOption.IGNORE_CASE)
        private val JSON = Json { ignoreUnknownKeys = true }

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        /**
         * Whether version [one] ("1.2.0") comes after [other]; a missing part counts as 0. A beta ("1.2.0-beta", "1.2.0-beta2") comes before
         * the version it is a beta of, and an alpha, a build for testers ("1.2.0-alpha2.1"), before the beta it leads to; anything else after
         * the numbers does not count.
         */
        fun isNewer(one: String, other: String): Boolean {
            val a = numbers(one)
            val b = numbers(other)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return step(one) > step(other)
        }

        /** Whether [version] is a build for testers. */
        fun isAlpha(version: String): Boolean = ALPHA.containsMatchIn(version)

        /** How far on the way to its release [version] is: beta 2 is 20, the alphas before it 11, 12; the version itself comes after all. */
        private fun step(version: String): Int {
            ALPHA.find(version)?.destructured?.let { (beta, build) -> return (beta.toInt() - 1) * 10 + build.toInt() }
            return BETA.find(version)?.let { (it.groupValues[1].toIntOrNull() ?: 1) * 10 } ?: Int.MAX_VALUE
        }

        private fun numbers(version: String): List<Int> =
            version.trimStart('v', 'V').takeWhile { it.isDigit() || it == '.' }.split('.').mapNotNull { it.toIntOrNull() }
    }
}
