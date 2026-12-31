package com.fahadali.onemusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * A stand-in for the network below the cache: serves [content] for any address, honouring the position and length asked for
 * ([shortNext]: the next response ends that many bytes early, as a truncated range does; [empty]: every response is empty). Records
 * every open; [refuse] fails the next opens with that HTTP status, [offline] fails them as a dropped connection.
 */
class FakeStream(private val content: ByteArray) : DataSource {
    val opened = mutableListOf<DataSpec>()
    var refuse: Int? = null
    var offline = false
    var shortNext = 0
    var empty = false
    private var position = 0L
    private var remaining = 0L
    private var uri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
        opened += dataSpec
        if (offline) throw IOException("no connection")
        refuse?.let { code ->
            throw HttpDataSource.InvalidResponseCodeException(code, "refused", null, emptyMap(), dataSpec, ByteArray(0))
        }
        uri = dataSpec.uri
        position = dataSpec.position
        val available = content.size - position
        val asked = if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else minOf(dataSpec.length, available)
        remaining = if (empty) 0 else (asked - shortNext).coerceAtLeast(0)
        shortNext = 0
        return if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else asked
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n = minOf(length.toLong(), remaining).toInt()
        System.arraycopy(content, position.toInt(), buffer, offset, n)
        position += n
        remaining -= n
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
    }

    fun factory() = DataSource.Factory { this }
}

/** Every byte [source] gives for [spec]. */
fun readAll(source: DataSource, spec: DataSpec): ByteArray {
    source.open(spec)
    try {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    } finally {
        source.close()
    }
}
