package com.fahadali.onemusic.ui.spotify

import android.content.Context
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Personal installation. No credentials, executables or account state shared with the importer. */
internal object SoloistSetup {
    private const val URL = "https://soloist-builds.spotifycdn.com/soloist_release_arm64.tar.gz"
    // Spotify Soloist 2.1.1. Reject a changed CDN artefact until it has been checked.
    private const val ARCHIVE = "613cd4a9ffaf2ef4272b5d9149c440845d2bc7d47d54963311612cb5cf4c1121"
    private const val BINARY = "c362ab5a18412ec92fd1aa17cfb749f5676951709ac26ed2174c2fa5987af1db"

    data class State(val busy: Boolean = false, val message: Int = 0, val running: Boolean = false,
                     val player: ConnectPlayer? = null, val discovery: SoloistDiscovery.State = SoloistDiscovery.State())
    val state = MutableStateFlow(State())

    fun installed(context: Context) = SoloistRuntime.binary(context).isFile
    fun configured(context: Context) = File(SoloistRuntime.home(context), "data/configured").isFile

    fun reserve(next: State): Boolean {
        val current = state.value
        return !current.busy && !current.running && state.compareAndSet(current, next)
    }

    private fun run(context: Context, message: Int, failure: Int, action: (Context) -> Unit) {
        if (!reserve(State(busy = true, message = message))) return
        val app = context.applicationContext
        app.graph.appScope.launch(Dispatchers.IO) {
            state.value = try {
                action(app)
                State()
            } catch (error: SetupError) {
                State(message = error.messageId)
            } catch (_: Exception) {
                State(message = failure)
            }
        }
    }

    fun download(context: Context) = run(context, R.string.soloist_downloading, R.string.soloist_download_error) { app ->
        val dir = SoloistRuntime.install(app)
        val archive = File(dir, "release.tmp")
        val next = File(dir, "soloist.tmp")
        try {
            val http = OkHttpClient.Builder().followRedirects(false).callTimeout(90, TimeUnit.SECONDS).build()
            http.newCall(Request.Builder().url(URL).build()).execute().use { response ->
                check(response.isSuccessful)
                response.body.byteStream().use { input ->
                    archive.outputStream().use { out ->
                        val buffer = ByteArray(32768)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= 32 * 1024 * 1024)
                            out.write(buffer, 0, count)
                        }
                    }
                }
            }
            if (!matches(archive, ARCHIVE)) throw SetupError(R.string.soloist_update_required)
            GZIPInputStream(archive.inputStream().buffered()).use { extract(it, next) }
            verify(next)
            // Probe before replacing the last working binary.
            val probe = process(app, dir, listOf("--version"), executable = next)
            if (!completed(probe)) throw SetupError(R.string.soloist_runtime_error)
            check(next.renameTo(SoloistRuntime.binary(app)))
        } finally {
            archive.delete()
            next.delete()
        }
    }

    /** The input is a verified tar. Never use an archive path as a destination. */
    internal fun extract(input: InputStream, destination: File) {
        val stream = java.io.DataInputStream(input)
        val header = ByteArray(512)
        repeat(16) {
            stream.readFully(header)
            val name = String(header, 0, 100, Charsets.US_ASCII).trimEnd('\u0000')
            val size = String(header, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ').toInt(8)
            require(size in 1..64 * 1024 * 1024)
            if (name == "soloist") {
                destination.outputStream().use { out ->
                    val buf = ByteArray(32768)
                    var left = size
                    while (left > 0) {
                        val n = minOf(buf.size, left)
                        stream.readFully(buf, 0, n)
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
                return
            }
            val padded = (size + 511) / 512 * 512
            check(stream.skipBytes(padded) == padded)
        }
        error("No Soloist executable")
    }

    fun save(context: Context, key: String) = run(context, R.string.soloist_saving, R.string.soloist_key_error) { app ->
        require(key.length in 1..4096 && key.none { it.isWhitespace() || it.isISOControl() })
        val dir = SoloistRuntime.install(app)
        val data = File(dir, "data")
        val setup = process(app, dir, listOf("setup-api-key", "-D", data.path))
        check(completed(setup, key))
        File(data, "configured").writeText("1")
    }

    fun forget(context: Context) = run(context, R.string.soloist_removing, R.string.soloist_remove_error) { app ->
        val dir = SoloistRuntime.home(app)
        check(File(dir, "data").deleteRecursively())
        check(File(dir, "cache").deleteRecursively())
    }

    private fun completed(process: Process, input: String? = null): Boolean {
        try {
            process.outputStream.bufferedWriter().use { out -> if (input != null) out.appendLine(input) }
            return process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    internal fun matches(file: File, hash: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val bytes = ByteArray(65536)
            while (true) {
                val n = input.read(bytes)
                if (n < 0) break
                digest.update(bytes, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == hash
    }

    private fun verify(binary: File) {
        if (!matches(binary, BINARY)) throw SetupError(R.string.soloist_update_required)
    }

    fun process(context: Context, dir: File, args: List<String>, fifo: File? = null,
                executable: File = SoloistRuntime.binary(context)): Process {
        verify(executable)
        return ProcessBuilder(SoloistRuntime.command(context, dir, executable) + args).apply {
            directory(dir)
            SoloistRuntime.environment(context, dir, environment())
            if (fifo != null) environment()["SQUARE_PCM_FIFO"] = fifo.path
            // Only the running receiver needs the pairing endpoint. Never pipe key setup output.
            if (fifo != null) redirectErrorStream(true) else {
                redirectOutput(File("/dev/null"))
                redirectError(File("/dev/null"))
            }
        }.start()
    }
}

internal class SetupError(val messageId: Int) : Exception()
