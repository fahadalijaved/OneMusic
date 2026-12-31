package com.fahadali.onemusic.report

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import com.fahadali.onemusic.AppGraph
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.StringListKey
import com.fahadali.onemusic.engine.settings.TextKey
import com.fahadali.onemusic.engine.update.AppUpdates
import com.fahadali.onemusic.graph
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a problem report says about the app and the phone: versions, the settings that are not as they came, how the app ended the last
 * times, its last crash and its last messages. No account, nothing typed, and web addresses only up to their host. The listener reads it
 * and sends it; the app itself sends nothing.
 */
object ProblemReport {
    private const val LOG_CHARS = 60_000
    private const val EXITS = 5

    /** The report's text. Reads files: it moves itself off the main thread. */
    suspend fun text(context: Context): String = withContext(Dispatchers.IO) {
        val graph = context.graph
        buildString {
            appendLine("OneMusic ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}${if (BuildConfig.DEBUG) ", debug" else ""})")
            appendLine(phone())
            appendLine(screen(context))
            appendLine("Network: ${graph.runtime.flow(NETWORK_STATE).value.name.lowercase()}; YouTube Music: ${account(graph)}")
            val changed = changed(graph)
            appendLine("Settings changed: ${changed.ifEmpty { "none" }}")
            exits(context).takeIf { it.isNotEmpty() }?.let {
                appendLine()
                appendLine("How the app ended before:")
                it.forEach(::appendLine)
            }
            CrashKeeper.last(context)?.let {
                appendLine()
                appendLine("Last crash:")
                appendLine(clean(it))
            }
            appendLine()
            appendLine("Last messages:")
            appendLine(clean(TrackLog.recent(LOG_CHARS)).ifEmpty { "none" })
        }
    }

    /** "SM-F976B, Android 17, One UI 9.5". */
    fun phone(): String = listOfNotNull(
        "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
        "Android ${Build.VERSION.RELEASE}",
        oneUi()?.let { "One UI $it" },
    ).joinToString(", ")

    /** One UI's version, which Samsung keeps in a field of its own (90500 more than nothing is 9.5); null on other phones. */
    @SuppressLint("PrivateApi", "SoonBlockedPrivateApi")
    private fun oneUi(): String? = runCatching {
        val platform = Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT").getInt(null) - 90_000
        if (platform < 10_000) null else "${platform / 10_000}.${platform % 10_000 / 100}"
    }.getOrNull()

    private fun screen(context: Context): String {
        val now = context.resources.configuration
        val saving = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        return "Screen: ${now.screenWidthDp} x ${now.screenHeightDp} dp, text ${"%.2f".format(Locale.US, now.fontScale)}, " +
            "language ${now.locales[0].toLanguageTag()}${if (saving) ", power saving" else ""}"
    }

    private fun account(graph: AppGraph): String = when (graph.accountManager.state.value) {
        is AccountState.SignedIn -> "signed in"
        is AccountState.Expired -> "has to sign in again"
        AccountState.Restoring -> "signing in"
        AccountState.SignedOut -> "signed out"
    }

    /** The settings that are not as they came, except what was typed or picked by name (a server, folders, pins). */
    private fun changed(graph: AppGraph): String = Keys.all.filter { it !is TextKey && it !is StringListKey }
        .mapNotNull { key -> graph.settings[key].takeIf { it != key.default }?.let { "${key.name}=$it" } }
        .joinToString(", ")

    private fun exits(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val ends = runCatching { context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, EXITS) }.getOrNull().orEmpty()
        return ends.map { "${clock.format(Date(it.timestamp))} ${reason(it.reason)}${it.description?.let { said -> ": " + clean(said).take(200) }.orEmpty()}" }
    }

    private fun reason(code: Int): String = when (code) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash in native code"
        ApplicationExitInfo.REASON_ANR -> "did not answer"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "memory was short"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the user"
        ApplicationExitInfo.REASON_USER_STOPPED -> "stopped by the user"
        ApplicationExitInfo.REASON_EXIT_SELF -> "ended by itself"
        ApplicationExitInfo.REASON_SIGNALED -> "stopped by a signal"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "used too much"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission changed"
        else -> "reason $code"
    }

    /** Without addresses beyond their host, e-mail addresses, and long keys. */
    internal fun clean(text: String): String = text
        .replace(ADDRESS, "$1/…")
        .replace(EMAIL, "<e-mail>")
        .replace(LONG_KEY, "<key>")

    private val ADDRESS = Regex("""(https?://[^/\s"?]+)[/?][^\s"]*""")
    private val EMAIL = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
    private val LONG_KEY = Regex("""(?<![\w./$-])(?=[\w-]*\d)[\w-]{40,}""")

    /** The form for a new report on GitHub, with the versions and the phone filled in. */
    fun onGitHub(): Intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("https://github.com/${AppUpdates.REPO}/issues/new").buildUpon()
            .appendQueryParameter("template", "bug_report.yml")
            .appendQueryParameter("version", BuildConfig.VERSION_NAME)
            .appendQueryParameter("phone", phone())
            .build(),
    )
}
