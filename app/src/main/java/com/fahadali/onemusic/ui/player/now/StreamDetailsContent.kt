package com.fahadali.onemusic.ui.player.now

import android.content.Context
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.runtime.NetworkState

/**
 * What Stream details shows for a [StreamStatus]: a big status ([hero]) with a short line under it ([subline]), the figures that
 * apply as tiles, whether the speed graph applies (only while bytes move, or moved, for this song: never for a file on the phone or
 * a song saved in full) and the technical details. Anything not known, or that does not apply to this song, is left out: there is
 * no "not known yet". Only while a song streams its four figures have their places from the start ([SteadyDetails] keeps them there).
 */
class StreamDetailsContent(
    val hero: String,
    val subline: String?,
    val tiles: List<Item>,
    val graph: Boolean,
    val rows: List<Item>,
) {
    /** A labelled figure (a tile) or detail (a row); [key] is its label's string id, stable across updates. */
    data class Item(val key: Int, val label: String, val value: String)

    companion object {
        /** The figures and the details, in the order they show. */
        val TILES = listOf(R.string.stream_details_speed, R.string.stream_details_ahead, R.string.stream_details_bitrate, R.string.stream_details_size)
        val ROWS = listOf(
            R.string.stream_details_source,
            R.string.stream_details_format,
            R.string.stream_details_sample_rate,
            R.string.stream_details_on_phone,
            R.string.stream_details_data,
            R.string.stream_details_finding,
            R.string.stream_details_stream_id,
            R.string.stream_details_network,
        )

        /** It plays, and nothing says yet whether it comes over the network or was on the phone all along. */
        fun unsure(st: StreamStatus): Boolean = st.phase == StreamPhase.STREAMING && !st.transferring && st.throughputBps == 0L

        fun of(context: Context, text: StreamStatusText, st: StreamStatus): StreamDetailsContent {
            fun s(id: Int, vararg args: Any) = context.getString(id, *args)
            val sep = s(R.string.stream_separator)
            val local = st.phase == StreamPhase.LOCAL
            val codecRate = text.codecAndRate(st)

            val hero = when (st.phase) {
                StreamPhase.NONE -> s(R.string.stream_details_title)
                StreamPhase.LOCAL -> s(R.string.stream_hero_local)
                StreamPhase.FINDING -> s(R.string.stream_hero_finding)
                StreamPhase.CONNECTING -> s(R.string.stream_hero_connecting)
                StreamPhase.BUFFERING -> s(R.string.stream_hero_loading)
                StreamPhase.STREAMING -> s(R.string.stream_streaming)
                StreamPhase.FROM_CACHE -> s(R.string.stream_from_cache)
                StreamPhase.SAVED -> s(R.string.stream_saved)
                StreamPhase.DOWNLOADED -> s(R.string.stream_downloaded)
                StreamPhase.WAITING_OFFLINE -> s(R.string.stream_hero_waiting)
                StreamPhase.RETRYING -> s(R.string.stream_hero_retrying)
                StreamPhase.FAILED -> s(R.string.stream_hero_failed)
            }
            val subline = when (st.phase) {
                StreamPhase.NONE -> null
                StreamPhase.LOCAL -> listOfNotNull(text.line(st), s(R.string.stream_hero_no_data)).joinToString(sep)
                StreamPhase.FINDING, StreamPhase.BUFFERING -> text.line(st)
                StreamPhase.CONNECTING -> s(R.string.stream_hero_connecting_line)
                StreamPhase.STREAMING -> listOfNotNull(
                    codecRate,
                    if (st.loadedToEnd) s(R.string.stream_all_loaded) else st.aheadMs.takeIf { it > 0 }?.let { s(R.string.stream_ahead, text.duration(it)) },
                ).joinToString(sep).ifEmpty { null }
                StreamPhase.FROM_CACHE -> listOfNotNull(
                    st.sizeBytes.takeIf { it > 0 }?.let { s(R.string.stream_saved_percent, text.percent(st)) },
                    s(R.string.stream_hero_rest_streams),
                ).joinToString(sep)
                StreamPhase.SAVED, StreamPhase.DOWNLOADED -> listOfNotNull(s(R.string.stream_hero_no_data), codecRate).joinToString(sep)
                StreamPhase.WAITING_OFFLINE -> s(R.string.stream_hero_waiting_line)
                StreamPhase.RETRYING -> listOfNotNull(s(R.string.stream_hero_attempt, st.attempt.coerceAtLeast(1)), text.problem(st.problem)).joinToString(sep)
                StreamPhase.FAILED -> text.problem(st.problem) ?: s(R.string.stream_problem_other)
            }

            val moving = st.transferring || st.phase == StreamPhase.BUFFERING
            val streamingPhase = st.phase == StreamPhase.BUFFERING || st.phase == StreamPhase.STREAMING || st.phase == StreamPhase.FROM_CACHE ||
                st.phase == StreamPhase.WAITING_OFFLINE || st.phase == StreamPhase.RETRYING
            // It comes in parts with rests between them: the speed is that of the last part meanwhile, and its place is kept.
            val streams = st.phase == StreamPhase.BUFFERING || st.phase == StreamPhase.STREAMING && !unsure(st)
            val tiles = listOfNotNull(
                when {
                    st.throughputBps > 0 && (streamingPhase || moving) -> text.speed(st.throughputBps)
                    streams -> s(R.string.stream_details_blank)
                    else -> null
                }?.let { Item(R.string.stream_details_speed, s(if (moving || st.throughputBps == 0L) R.string.stream_details_speed else R.string.stream_details_last_speed), it) },
                when {
                    !streamingPhase || unsure(st) -> null
                    st.loadedToEnd -> Item(R.string.stream_details_ahead, s(R.string.stream_tile_ahead), s(R.string.stream_tile_all))
                    st.aheadMs > 0 || streams -> Item(R.string.stream_details_ahead, s(R.string.stream_tile_ahead), text.duration(st.aheadMs))
                    else -> null
                },
                st.kbps.takeIf { it > 0 }?.let {
                    Item(R.string.stream_details_bitrate, s(R.string.stream_details_bitrate), s(if (st.kbpsEstimated) R.string.stream_tile_kbps_about else R.string.stream_kbps, it))
                },
                st.sizeBytes.takeIf { it > 0 }?.let { Item(R.string.stream_details_size, s(R.string.stream_details_size), text.size(it)) },
            )

            val graph = !local && st.phase != StreamPhase.NONE && st.phase != StreamPhase.SAVED && st.phase != StreamPhase.DOWNLOADED &&
                (moving || st.downloadedBytes > 0)

            val codec = StreamStatusText.codecName(st.codecMime)
            val container = StreamStatusText.containerName(st.containerMime)
            val network = st.phase == StreamPhase.FINDING || st.phase == StreamPhase.CONNECTING || st.phase == StreamPhase.BUFFERING ||
                st.phase == StreamPhase.STREAMING || st.phase == StreamPhase.WAITING_OFFLINE || st.phase == StreamPhase.RETRYING ||
                st.phase == StreamPhase.FAILED
            val rows = listOfNotNull(
                row(context, R.string.stream_details_source, when {
                    local -> s(R.string.stream_details_source_file)
                    st.phase == StreamPhase.NONE -> null
                    st.phase == StreamPhase.DOWNLOADED -> s(R.string.stream_details_source_download)
                    st.client != null -> s(R.string.stream_details_source_client, st.client!!)
                    else -> s(R.string.stream_details_source_youtube)
                }),
                row(context, R.string.stream_details_format, when {
                    codec != null && container != null -> s(R.string.stream_details_codec_in, codec, container)
                    else -> codec ?: container
                }),
                row(context, R.string.stream_details_sample_rate,
                    listOfNotNull(st.sampleRateHz.takeIf { it > 0 }?.let(text::khz), text.channels(st.channels)).joinToString(sep).ifEmpty { null }),
                row(context, R.string.stream_details_on_phone, when {
                    local || st.phase == StreamPhase.DOWNLOADED -> null
                    st.sizeBytes > 0 && st.cachedBytes >= st.sizeBytes -> s(R.string.stream_details_whole)
                    st.cachedBytes > 0 && st.sizeBytes > 0 -> s(R.string.stream_details_on_phone_value, text.percent(st), text.size(st.cachedBytes))
                    st.cachedBytes > 0 -> text.size(st.cachedBytes)
                    else -> null
                }),
                row(context, R.string.stream_details_data, st.downloadedBytes.takeIf { !local && it > 0 }?.let(text::size)),
                row(context, R.string.stream_details_finding, when {
                    local -> null
                    st.remembered -> s(R.string.stream_details_remembered)
                    st.phase == StreamPhase.FINDING -> text.tenths(st.findingMs)
                    st.resolveMs >= 0 -> findingValue(context, text, st)
                    else -> null
                }),
                row(context, R.string.stream_details_stream_id, st.itag.takeIf { !local && it > 0 }?.let { s(R.string.stream_details_itag, it) }),
                row(context, R.string.stream_details_network, if (!network) null else s(when (st.network) {
                    NetworkState.OFFLINE -> R.string.stream_details_offline
                    NetworkState.METERED -> R.string.stream_details_mobile
                    NetworkState.UNMETERED -> R.string.stream_details_wifi
                })),
            )
            return StreamDetailsContent(hero, subline, tiles, graph, rows)
        }

        private fun row(context: Context, label: Int, value: String?): Item? =
            value?.takeIf { it.isNotBlank() }?.let { Item(label, context.getString(label), it) }

        private fun findingValue(ctx: Context, text: StreamStatusText, st: StreamStatus): String {
            val steps = listOfNotNull(
                (st.askMs - st.checkMs).takeIf { it > 0 }?.let { ctx.getString(R.string.stream_details_finding_asking, text.tenths(it)) },
                st.checkMs.takeIf { it > 0 }?.let { ctx.getString(R.string.stream_details_finding_checking, text.tenths(it)) },
                st.extractMs.takeIf { it > 0 }?.let { ctx.getString(R.string.stream_details_finding_extracting, text.tenths(it)) },
            )
            val total = text.tenths(st.resolveMs)
            return if (steps.isEmpty()) total else ctx.getString(R.string.stream_details_finding_value, total, steps.joinToString(", "))
        }
    }
}
