package com.fahadali.onemusic.ui.player.now

import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.Keys

/** Hidden rows remember their positions. The times stay with the seek bar. */
enum class PlayerRow(val key: String, val setting: BooleanKey) {
    TITLE("title", Keys.PLAYER_TITLE),
    ACTIONS("actions", Keys.PLAYER_ACTIONS),
    PROGRESS("progress", Keys.PLAYER_PROGRESS),
    INFO("info", Keys.PLAYER_INFO),
    PLAYBACK("playback", Keys.PLAYER_PLAYBACK),
    VOLUME("volume", Keys.PLAYER_VOLUME);

    companion object {
        fun ordered(keys: List<String>): List<PlayerRow> {
            val rows = keys.mapNotNull { key -> entries.find { it.key == key } }.distinct().toMutableList()
            // Older layouts had the title under the cover and the status line under the times.
            if (TITLE !in rows) rows.add(0, TITLE)
            for (row in entries) if (row != INFO && row !in rows) rows.add(row)
            if (INFO !in rows) rows.add(rows.indexOf(PROGRESS) + 1, INFO)
            return rows
        }
    }
}

/** A place on the player's page, in pixels. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    /** This place on its way to [other]: 0 here, 1 there. */
    fun toward(other: Box, t: Float) = Box(
        PlayerSheetPose.lerp(left, other.left, t), PlayerSheetPose.lerp(top, other.top, t),
        PlayerSheetPose.lerp(right, other.right, t), PlayerSheetPose.lerp(bottom, other.bottom, t),
    )

    /** The same place on a page [width] wide that reads from right to left. */
    fun mirrored(width: Float) = Box(width - right, top, width - left, bottom)
}

/**
 * How a cover that fills its side of the page melts into the page's frost, in pixels: it is all there inside [solid], and nothing of it is
 * left at the edges of [gone]. Where the two have the same edge it simply goes on to there.
 */
data class Melt(val solid: Box, val gone: Box) {
    fun toward(other: Melt, t: Float) = if (t <= 0f) this else if (t >= 1f) other else Melt(solid.toward(other.solid, t), gone.toward(other.gone, t))
    fun mirrored(width: Float) = Melt(solid.mirrored(width), gone.mirrored(width))

    companion object {
        /** Nothing of [cover] melts: it ends at its own edges, and from there a melt grows into it. */
        fun none(cover: Box) = Melt(cover, cover)
    }
}

/** The window the page stands in, in pixels: its size, what the system's bars take of its sides, and Android's names for it. */
data class PageWindow(
    val width: Float,
    val height: Float,
    val density: Float,
    /** The smallest width in dp (the resources' sw...). */
    val smallest: Int,
    val landscape: Boolean,
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
    val rtl: Boolean = false,
) {
    /** An unfolded phone or a tablet: the queue has a place of its own beside the player. */
    val large: Boolean get() = smallest >= LARGE

    companion object {
        /** One UI 9.5's one switch between a phone's player and a large screen's. */
        const val LARGE = 500
    }
}

/**
 * Where everything on Now Playing's page stands, as One UI 9.5 has it: worked out from the window's size alone ([of]), so the page is the
 * same page on every phone. The numbers are shares of the window's width and height, or dp.
 *
 * - **Upright** all is one column: the cover, the title and artist right under it, and from the bottom up the big buttons, the seek
 *   bar and the row of small buttons. What the screen has too much of stands between the artist and the small buttons.
 * - **A phone held sideways** has the cover at the start (45 %) and the rest beside it, spread over the height.
 * - **On a large screen** the queue may stand open at the start (45 %), and the column is beside it. Without it an upright one is as a
 *   phone's, one held sideways has the cover at the start.
 *
 * What One UI does not have stands where it leaves room: the volume bar in the space under the big buttons, the status line in a row of its
 * own under the times, clear of the seek bar for a finger ([statusAlone]); in a window too low for one more row, between the times. A cover too large for what is left over the buttons (a small or a split screen) is as large as fits.
 */
data class PlayerPlaces(
    val bar: Box,
    /** The song's cover while it plays, and while it is paused. */
    val cover: Box,
    val coverPaused: Box,
    /** The cover's own page: a swipe crosses it. */
    val pane: Box,
    val info: Box,
    val infoPaused: Box,
    /** The column the title and the buttons stand in. */
    val column: Box,
    val options: Box,
    val optionsPaused: Box,
    val seek: Box,
    /** The elapsed time and the one at the end; their figures stand at the top of these. */
    val elapsed: Box,
    val remaining: Box,
    val status: Box,
    /** The status line has a row of its own, and its text stands in the middle of it; else it is level with the times beside it. */
    val statusAlone: Boolean,
    val transport: Box,
    val volume: Box?,
    /** The small cover and the song's name over the lyrics, and the lyrics under them, as far as they reach with the buttons gone. */
    val head: Box,
    val lyrics: Box,
    /** Where the lyrics end over the buttons (their own bottom: nothing is under them). */
    val lyricsCut: Float,
    /** The action row's resting place when lyrics replace the cover. */
    val optionsLow: Float,
    /** Where the cover goes while the lyrics have its place; null: there is no room. */
    val corner: Box?,
    val queue: Box,
    /** How much of the lyrics' head there is: 1 in a column, 0 with the cover beside the title, which stays where it is. */
    val headed: Float,
    /** The heart beside the title (the full cover has it there); null: it is one of the small buttons. */
    val heart: Box?,
    /** How much of a full cover there is (0..1): the title stands at the start of its line as far as that. */
    val full: Float,
    val melt: Melt,
) {
    /** Where a finger finds the cover: in its own column, and of a full one what is over the title. */
    val touch: Box get() = Box(
        pane.left, minOf(cover.top, coverPaused.top), pane.right,
        maxOf(cover.bottom, coverPaused.bottom).let { if (full > 0f && headed > 0f) minOf(it, melt.gone.bottom, info.top) else it },
    )

    /** The seek time may replace the action buttons only when they immediately precede the slider. */
    val actionsAboveSeek: Boolean get() = options.top < seek.top && transport.top !in options.top..<seek.top &&
        info.top !in options.top..<seek.top && status.top !in options.top..<seek.top &&
        (volume == null || volume.top !in options.top..<seek.top)

    /** These on their way to [other] (0..1). What cannot be in between is the nearer one's. */
    fun toward(other: PlayerPlaces, t: Float): PlayerPlaces {
        if (t <= 0f) return this
        if (t >= 1f) return other
        val near = if (t < 0.5f) this else other
        return PlayerPlaces(
            bar.toward(other.bar, t), cover.toward(other.cover, t), coverPaused.toward(other.coverPaused, t), pane.toward(other.pane, t),
            info.toward(other.info, t), infoPaused.toward(other.infoPaused, t), column.toward(other.column, t),
            options.toward(other.options, t), optionsPaused.toward(other.optionsPaused, t), seek.toward(other.seek, t),
            elapsed.toward(other.elapsed, t), remaining.toward(other.remaining, t), status.toward(other.status, t), near.statusAlone,
            transport.toward(other.transport, t), if (volume != null && other.volume != null) volume.toward(other.volume, t) else near.volume,
            head.toward(other.head, t), near.lyrics, near.lyricsCut, optionsLow + (other.optionsLow - optionsLow) * t,
            if (corner != null && other.corner != null) corner.toward(other.corner, t) else near.corner,
            queue.toward(other.queue, t), PlayerSheetPose.lerp(headed, other.headed, t),
            if (heart != null && other.heart != null) heart.toward(other.heart, t) else near.heart,
            PlayerSheetPose.lerp(full, other.full, t), melt.toward(other.melt, t),
        )
    }

    private fun mirrored(width: Float) = PlayerPlaces(
        bar.mirrored(width), cover.mirrored(width), coverPaused.mirrored(width), pane.mirrored(width), info.mirrored(width),
        infoPaused.mirrored(width), column.mirrored(width), options.mirrored(width), optionsPaused.mirrored(width), seek.mirrored(width),
        elapsed.mirrored(width), remaining.mirrored(width), status.mirrored(width), statusAlone, transport.mirrored(width), volume?.mirrored(width),
        head.mirrored(width), lyrics.mirrored(width), lyricsCut, optionsLow, corner?.mirrored(width), queue.mirrored(width), headed,
        heart?.mirrored(width), full, melt.mirrored(width),
    )

    companion object {
        /**
         * The places in [window], with the queue ([queueOpen]) at the start of a large screen. [infoHeight]: the title and the artist as
         * they are; [headHeight]: the row over the lyrics. [withVolume]: the volume bar is there. [largeCover]: the cover takes what room there
         * is, and stands in the middle of it; else it is as large as One UI has it. [fullCover]: it fills its side of the page from edge to
         * edge instead, the same while paused, and melts into the frost before the title, which stands right over the buttons; in a window
         * too low for that it is as it was. [heartApart]: the heart stands beside the title.
         */
        fun of(window: PageWindow, infoHeight: Float, headHeight: Float, queueOpen: Boolean, withVolume: Boolean, withStatus: Boolean = true, order: List<PlayerRow> = PlayerRow.entries, withProgress: Boolean = true, largeCover: Boolean = false, fullCover: Boolean = false, heartApart: Boolean = false): PlayerPlaces {
            val places = leftToRight(window.copy(rtl = false, left = if (window.rtl) window.right else window.left, right = if (window.rtl) window.left else window.right), infoHeight, headHeight, queueOpen, withVolume, withStatus, order, withProgress, largeCover, fullCover, heartApart)
            return if (window.rtl) places.mirrored(window.width) else places
        }

        /**
         * The card player of an upright phone: a large rounded cover, the title at the start with the heart and add beside it
         * ([apart] of them), then from the bottom up the volume bar, the small buttons, the big buttons and the seek bar. The status
         * line is small at the bottom middle of the cover: under the card one, over the full one's lower edge.
         */
        fun card(
            window: PageWindow, infoHeight: Float, headHeight: Float, withVolume: Boolean, withActions: Boolean,
            withProgress: Boolean, withPlayback: Boolean, apart: Int, fullCover: Boolean = false, withStatus: Boolean = true,
            actions: Int = 3, withModes: Boolean = true,
        ): PlayerPlaces {
            fun dp(value: Float) = value * window.density
            val w = window.width
            val h = window.height
            val start = if (window.rtl) window.right else window.left
            val end = w - if (window.rtl) window.left else window.right
            val foot = h - window.bottom
            val short = foot - window.top < dp(700f)
            val bar = Box(start, window.top, end, window.top + dp(BAR_DP))
            val rowStart = start + MARGIN * w
            val rowEnd = end - MARGIN * w
            val ends = dp(SEEK_SIDE_DP)

            val volumeHeight = if (withVolume) dp(VOLUME_DP) else 0f
            val actionsHeight = if (withActions) dp(if (short) 48f else 56f) else 0f
            // With the full cover all of it stands higher. Without the small buttons it keeps off the window's edge.
            val lift = if (fullCover) dp(if (short) 20f else 48f) else 0f
            val actionsTop = foot - dp(if (!withActions) 30f else if (short) 8f else 22f) - lift - actionsHeight
            val volumeTop = actionsTop - volumeHeight
            val transportHeight = if (withPlayback) dp(if (short) 72f else 88f) else 0f
            val transportTop = volumeTop - transportHeight
            val seekTop = transportTop - if (withProgress) dp(if (short) 42f else 44f) else 0f
            val infoTop = seekTop - infoHeight - dp(if (short) 6f else 14f)

            // A few small buttons keep closer together; many have the whole row.
            val inset = if (actions <= 3) dp(CARD_ACTIONS_INSET_DP) else 0f
            val options = Box(rowStart + inset, actionsTop, rowEnd - inset, actionsTop + actionsHeight)
            // Without shuffle and repeat the three big buttons don't spread to the edges.
            val modesInset = if (withModes) 0f else CARD_NO_MODES * w
            val transport = Box(rowStart + modesInset, transportTop, rowEnd - modesInset, transportTop + transportHeight)
            val seek = Box(rowStart, seekTop, rowEnd, seekTop + if (withProgress) dp(SEEK_DP) else 0f)
            val volume = if (withVolume) Box(rowStart + ends, volumeTop, rowEnd - ends, volumeTop + volumeHeight) else null
            val timesTop = if (withProgress) seek.top + dp(23f) else seek.top
            val timesEnd = if (withProgress) timesTop + dp(TIMES_DP) else timesTop
            val elapsed = Box(seek.left + ends, timesTop, seek.left + ends + dp(64f), timesEnd)
            val remaining = Box(seek.right - ends - dp(64f), timesTop, seek.right - ends, timesEnd)

            // The cover takes the room between the bar and the title, and stands in the middle of it.
            val from = bar.bottom
            val statusHeight = dp(20f)
            val under = if (withStatus) statusHeight + dp(16f) else dp(if (short) 12f else 24f)
            val room = infoTop - under - from - dp(8f)
            val size = minOf(end - start - 2 * dp(CARD_COVER_SIDE_DP), room).coerceAtLeast(0f)
            val middle = (start + end) / 2f
            var cover = square(middle, from + dp(8f) + (room - size).coerceAtLeast(0f) / 2f, size)
            val less = size * CARD_PAUSED
            var coverPaused = square(middle, cover.centerY - less / 2f, less)
            var melt = Melt.none(cover)
            if (fullCover) {
                // From edge to edge under the bar, melting into the page by the title.
                val until = minOf(FULL_HEIGHT * w, infoTop + infoHeight / 2f)
                val all = maxOf(w, until)
                cover = square(w / 2f, (until - all) / 2f, all)
                coverPaused = cover
                melt = Melt(Box(0f, 0f, w, FULL_SOLID * until), Box(0f, 0f, w, until))
            }

            val statusTop = if (fullCover) infoTop - statusHeight - dp(6f) else cover.bottom + dp(6f)
            val status = Box(start + dp(CARD_COVER_SIDE_DP), statusTop, end - dp(CARD_COVER_SIDE_DP), statusTop + statusHeight)

            // The heart and add stand beside the title; [heart] is the first of their places.
            val slot = dp(HEART_DP)
            val slotsEnd = rowEnd - ends + dp(HEART_OVER_DP)
            val slotsStart = slotsEnd - apart * slot
            val info = Box(rowStart + ends, infoTop, if (apart > 0) slotsStart else rowEnd - ends, infoTop + infoHeight)
            val heart = if (apart > 0) Box(slotsStart, info.centerY - slot / 2f, slotsStart + slot, info.centerY + slot / 2f) else null

            val head = Box(start, bar.bottom, end, bar.bottom + headHeight)
            // The title goes up to the head row over the lyrics and the queue: they reach down to the seek bar.
            val list = seekTop - dp(8f)
            val headInset = (headHeight - dp(HEAD_COVER_DP)) / 2f
            val cornerLeft = start + dp(HEAD_SIDE_DP)
            val places = PlayerPlaces(
                bar = bar, cover = cover, coverPaused = coverPaused, pane = Box(start, 0f, end, h), info = info, infoPaused = info,
                column = Box(start, 0f, end, h), options = options, optionsPaused = options, seek = seek, elapsed = elapsed,
                remaining = remaining, status = status, statusAlone = true, transport = transport, volume = volume, head = head,
                lyrics = Box(start, head.bottom, end, foot), lyricsCut = (list - head.bottom).coerceAtLeast(0f), optionsLow = options.top,
                corner = Box(cornerLeft, head.top + headInset, cornerLeft + dp(HEAD_COVER_DP), head.top + headInset + dp(HEAD_COVER_DP)),
                queue = Box(start, 0f, end, list), headed = 1f, heart = heart, full = if (fullCover) 1f else 0f, melt = melt,
            )
            return if (window.rtl) places.mirrored(w) else places
        }

        private fun leftToRight(window: PageWindow, infoHeight: Float, headHeight: Float, queueOpen: Boolean, withVolume: Boolean, withStatus: Boolean, order: List<PlayerRow>, withProgress: Boolean, largeCover: Boolean, fullCover: Boolean, heartApart: Boolean): PlayerPlaces {
            val w = window.width
            val h = window.height
            val large = window.large
            val land = window.landscape
            val besideQueue = large && queueOpen
            /** The cover has a side of its own, beside the title and the buttons. */
            val beside = land && !besideQueue
            fun dp(value: Float) = value * window.density

            val start = window.left
            val end = w - window.right
            val foot = h - window.bottom
            val middle = start + CENTRE * (end - start)
            val barHeight = dp(if (h >= dp(TALL_ENOUGH_DP)) BAR_DP else BAR_LOW_DP)
            val bar = Box(start, window.top, end, window.top + barHeight)
            val columnStart = if (beside || besideQueue) middle else start
            val pane = if (beside) Box(start, 0f, middle, h) else Box(columnStart, 0f, end, h)

            // From the bottom up: the big buttons, the seek bar, the small buttons.
            val side = MARGIN * w
            val rowStart = columnStart + side
            val rowEnd = end - side
            val under = when {
                land -> 0f
                window.smallest >= 600 -> 0.06f
                large -> 0.037f
                else -> 0.045f
            } * h
            // The usual bottom margin already includes the slider. Leave a small edge when it is turned off.
            val volumeRoom = dp(VOLUME_DP + VOLUME_UNDER_DP)
            val bottomGap = when {
                withVolume -> maxOf(under, volumeRoom) - dp(VOLUME_DP)
                land -> 0f
                else -> maxOf(dp(8f), under - volumeRoom)
            }
            val compact = beside && foot - bar.bottom < dp(260f)
            val actionSize = dp(if (compact) 48f else OPTIONS_DP)
            val titlePadding = dp(if (compact) 0f else 4f)
            val statusHeight = dp(if (compact) 22f else STATUS_DP)
            val buttonHeight = dp(if (large && window.smallest < 600) 72f else 84f)
            val timesDown = dp(if (large) 29f else 23f)
            val near = if (large) 0.027f * h else dp(8f)
            val row = maxOf(near, timesDown + dp(TIMES_DP + STATUS_DP - STATUS_OVER_DP - SEEK_DP))
            val actionsGap = if (large) 0.017f * h else 0f
            val actionsHeight = if (PlayerRow.ACTIONS in order) actionSize + actionsGap else 0f
            val visible = order.filterNot { (it == PlayerRow.VOLUME && !withVolume) || (it == PlayerRow.INFO && !withStatus) }
            val titleAtCover = visible.firstOrNull() == PlayerRow.TITLE
            val titleRoom = if (titleAtCover) infoHeight else 0f
            val movedTitle = if (!titleAtCover && PlayerRow.TITLE in visible) infoHeight + 2 * titlePadding else 0f
            // Keep the original compact, shared line only while information follows the seek bar.
            val attached = visible.getOrNull(visible.indexOf(PlayerRow.PROGRESS) + 1) == PlayerRow.INFO
            val ownStatus = withStatus && !attached
            val rows = visible.filterNot { (it == PlayerRow.TITLE && titleAtCover) || (it == PlayerRow.INFO && attached) }
            // The seek labels can extend into the empty edge of a button row, but not over the volume slider or navigation bar.
            val afterSeek = rows.getOrNull(rows.indexOf(PlayerRow.PROGRESS) + 1)
            val separate = afterSeek == null || afterSeek == PlayerRow.VOLUME || afterSeek == PlayerRow.TITLE || afterSeek == PlayerRow.INFO
            val over = if (beside) maxOf(if (large) window.top + 0.24f * h else 0.2f * h, bar.bottom) else bar.bottom + 0.025f * h + dp(LEAST_DP + 4f)
            val shortGap = if (compact) timesDown + dp(TIMES_DP - SEEK_DP) else near + if (separate) dp(TIMES_OVER_DP) else 0f
            val fullGap = row + if (separate) dp(STATUS_OVER_DP) else 0f
            // A short landscape window may need a shorter playback row to fit the title above the first control.
            val availableHeight = foot - bottomGap - actionsHeight - (if (withVolume) dp(VOLUME_DP) else 0f) -
                movedTitle - (if (ownStatus) statusHeight else 0f)
            val compactProgress = if (withProgress) dp(SEEK_DP) + shortGap else if (attached) dp(STATUS_DP) else 0f
            val transportHeight = when {
                PlayerRow.PLAYBACK !in rows -> 0f
                beside -> (availableHeight - over - titleRoom - compactProgress).coerceIn(dp(48f), buttonHeight)
                else -> buttonHeight
            }
            val beforeProgress = availableHeight - transportHeight
            val statusAlone = ownStatus || (attached && (!withProgress || !compact && beforeProgress - fullGap - dp(SEEK_DP) >= over + titleRoom))
            val progressHeight = if (withProgress && statusAlone && attached) dp(SEEK_DP) + fullGap else compactProgress
            // Spend only spare height on spacing. Hidden controls leave no gap behind.
            val blockTop = beforeProgress - progressHeight
            val gaps = (rows.count { it != PlayerRow.PROGRESS || progressHeight > 0f } - 1).coerceAtLeast(0)
            val rowGap = if (gaps == 0 || compact) 0f else ((blockTop - over - titleRoom) / gaps).coerceIn(0f, dp(4f))
            val lowest = blockTop - gaps * rowGap
            val ends = dp(SEEK_SIDE_DP)
            var cursor = lowest
            var titleTop = lowest
            var statusTop = lowest
            var actionTop = lowest
            var seekTop = lowest
            var transportTop = lowest
            var volume: Box? = null
            for (item in rows) {
                if (item == PlayerRow.PROGRESS && progressHeight == 0f) {
                    seekTop = cursor
                    continue
                }
                if (cursor > lowest) cursor += rowGap
                when (item) {
                    PlayerRow.TITLE -> {
                        titleTop = cursor + titlePadding
                        cursor += movedTitle
                    }
                    PlayerRow.INFO -> {
                        statusTop = cursor
                        cursor += statusHeight
                    }
                    PlayerRow.ACTIONS -> {
                        actionTop = cursor
                        cursor += actionsHeight
                    }
                    PlayerRow.PROGRESS -> {
                        seekTop = cursor
                        cursor += progressHeight
                    }
                    PlayerRow.PLAYBACK -> {
                        transportTop = cursor
                        cursor += transportHeight
                    }
                    PlayerRow.VOLUME -> {
                        volume = Box(rowStart + ends, cursor, rowEnd - ends, cursor + dp(VOLUME_DP))
                        cursor += dp(VOLUME_DP)
                    }
                }
            }
            val transport = Box(rowStart, transportTop, rowEnd, transportTop + transportHeight)
            val seek = Box(rowStart, seekTop, rowEnd, seekTop + if (withProgress) dp(SEEK_DP) else 0f)

            // From the top down: the cover, and the title under or beside it.
            var small: Float
            var size: Float
            when {
                besideQueue && land -> {
                    val column = (1 - CENTRE) * w
                    size = minOf((if (window.smallest >= 800) 0.37f else 0.48f) * column, 0.32f * h)
                    small = minOf((if (window.smallest >= 800) 0.32f else 0.37f) * column, 0.28f * h)
                }
                besideQueue -> {
                    val column = (1 - CENTRE) * w
                    size = (if (window.smallest >= 800) 0.64f else 0.68f) * column
                    small = (if (window.smallest >= 800) 0.5f else 0.46f) * column
                }
                beside -> {
                    size = minOf((if (large) 0.75f else 0.8f) * CENTRE * w, 0.75f * h)
                    small = maxOf((if (large) 0.46f else 0.54f) * CENTRE * w, dp(SMALLEST_DP))
                }
                large -> {
                    size = minOf(0.38f * w, 0.36f * h)
                    small = maxOf(0.25f * w, dp(SMALLEST_DP))
                }
                else -> {
                    val most = when {
                        window.smallest >= 360 -> 0.37f
                        window.smallest >= 320 -> 0.34f
                        else -> 0.4f
                    }
                    val extra = (if (withVolume) 0f else dp(VOLUME_DP)) + (if (withStatus) 0f else row - near)
                    size = minOf(0.9f * w, minOf(0.85f * w, most * h) + extra * 0.6f)
                    small = maxOf(0.47f * w, dp(SMALLEST_DP))
                }
            }
            val usual = size
            if (largeCover) {
                size = when {
                    beside -> minOf(LARGER * size, 0.75f * h)
                    large -> LARGER * size
                    else -> LARGE_COVER * w
                }
                small *= size / usual
            }
            var cover: Box
            var coverPaused: Box
            var infoTop: Float
            var infoPausedTop: Float
            if (beside) {
                val x = (start + COVER_START * w + middle) / 2f
                val y = (window.top + foot) / 2f
                cover = square(x, y - size / 2f, size)
                val less = minOf(small, size)
                coverPaused = square(x, y - less / 2f, less)
                // In a wide window the lyrics take the left pane. Use the space above the
                // controls in the right pane for the cover, keeping the artist clear of row one.
                val preferred = if (large) lowest - titleRoom - dp(24f) else 0.2f * h
                infoTop = maxOf(bar.bottom, minOf(preferred, lowest - titleRoom))
                infoPausedTop = infoTop
            } else {
                val x = (columnStart + end) / 2f
                var from = maxOf((if (!large) 0.12f else if (window.smallest >= 800 && !land) 0.14f else 0.11f) * h, bar.bottom)
                val gap = 0.025f * h
                // No larger than the room it has over the small buttons, its title and artist included.
                var room = lowest - from - gap - titleRoom - dp(4f)
                val free = lowest - bar.bottom - gap - titleRoom
                if (largeCover) room = maxOf(minOf(usual, room), free - 2 * dp(LARGE_COVER_CLEAR_DP))
                size = minOf(size, room).coerceAtLeast(0f)
                if (size < dp(LEAST_DP)) size = 0f
                if (largeCover && size > 0f) from = bar.bottom + (free - size) / 2f
                cover = square(x, from, size)
                val less = minOf(small, size)
                val drop = if (land) 0f else dp(if (window.smallest >= 800) 50f else 30f)
                coverPaused = square(x, from + minOf(drop, size - less), less)
                infoTop = if (size > 0f) cover.bottom + gap else maxOf(bar.bottom, minOf(from, lowest - infoHeight))
                infoPausedTop = if (size > 0f) minOf(coverPaused.bottom + 0.034f * h, maxOf(infoTop, lowest - infoHeight)) else infoTop
            }
            val heartEnd = rowEnd - ends + dp(HEART_OVER_DP)
            var full = 0f
            var melt = Melt.none(cover)
            if (fullCover) {
                val low = if (titleAtCover) maxOf(bar.bottom, lowest - titleRoom - dp(if (compact) 4f else TITLE_OVER_DP)) else lowest
                val from = if (besideQueue) FULL_BESIDE_QUEUE * w else 0f
                val to = if (beside) FULL_BESIDE * w else w
                val until = if (beside) h else minOf(FULL_HEIGHT * (to - from), low + titleRoom / 2f)
                if (beside || until >= dp(FULL_LEAST_DP)) {
                    full = 1f
                    val all = maxOf(to - from, until)
                    cover = square((from + to) / 2f, (until - all) / 2f, all)
                    coverPaused = cover
                    infoTop = low
                    infoPausedTop = low
                    melt = Melt(
                        Box(
                            if (besideQueue) from + FULL_START * w else from, 0f,
                            if (beside) FULL_SOLID_BESIDE * to else to, if (beside) h else FULL_SOLID * until,
                        ),
                        Box(from, 0f, to, until),
                    )
                }
            }
            val across = maxOf((1 - WORDS) / 2f * (end - columnStart), if (heartApart) end - heartEnd + dp(HEART_DP) else 0f)
            fun info(top: Float) = if (full == 0f) Box(columnStart + across, top, end - across, top + infoHeight)
            else Box(rowStart + ends, top, if (heartApart) heartEnd - dp(HEART_DP) else rowEnd - ends, top + infoHeight)
            val info = info(if (titleAtCover) infoTop else titleTop)
            val infoPaused = if (titleAtCover) info(infoPausedTop) else info
            // In landscape only the first row has room to move toward the artist.
            fun options(under: Box): Box {
                val top = if (land && titleAtCover && rows.firstOrNull() == PlayerRow.ACTIONS) maxOf(under.bottom, (under.bottom + actionTop) / 2f) else actionTop
                return Box(rowStart, top, rowEnd, top + if (actionsHeight > 0f) actionSize else 0f)
            }
            val options = options(info)

            val timesTop = if (withProgress) seek.top + timesDown else seek.top
            val timesEnd = when {
                !withProgress -> timesTop
                compact || statusAlone && attached -> timesTop + dp(TIMES_DP)
                else -> seek.bottom + near + dp(TIMES_OVER_DP)
            }
            val timeWidth = dp(if (large) 84f else 64f)
            val elapsed = Box(seek.left + ends, timesTop, seek.left + ends + timeWidth, timesEnd)
            val remaining = Box(seek.right - ends - timeWidth, timesTop, seek.right - ends, timesEnd)
            val status = when {
                ownStatus -> Box(rowStart + ends, statusTop, rowEnd - ends, statusTop + statusHeight)
                statusAlone -> Box(seek.left + ends, timesEnd, seek.right - ends, timesEnd + dp(STATUS_DP))
                else -> Box(elapsed.right, timesTop, remaining.left, timesEnd)
            }

            val head = Box(columnStart, bar.bottom, end, bar.bottom + headHeight)
            val list = if (rows.firstOrNull() == PlayerRow.ACTIONS) lowest + actionsHeight - dp(PANEL_OVER_SEEK_DP) else lowest
            val lyrics = if (beside) Box(start, bar.bottom, middle, foot) else Box(columnStart, head.bottom, end, foot)
            val corner = if (!beside) {
                val inset = (headHeight - dp(HEAD_COVER_DP)) / 2f
                val left = columnStart + dp(HEAD_SIDE_DP)
                Box(left, head.top + inset, left + dp(HEAD_COVER_DP), head.top + inset + dp(HEAD_COVER_DP))
            } else {
                val gap = dp(CORNER_GAP_DP)
                val endOfCover = if (titleAtCover) infoTop else lowest
                val available = endOfCover - bar.bottom - 2 * gap
                val room = minOf(if (large) 0.78f * (end - columnStart) else dp(CORNER_DP), available)
                if (room < CORNER_LEAST * dp(CORNER_DP)) null
                else square(info.centerX, bar.bottom + gap + (available - room) / 2f, room)
            }
            val queue = when {
                large -> if (queueOpen) Box(start, 0f, middle, h) else Box(start - middle, 0f, 0f, h)
                land -> Box(start, 0f, middle, h)
                else -> Box(start, 0f, end, list)
            }
            return PlayerPlaces(
                bar = bar, cover = cover, coverPaused = coverPaused, pane = pane, info = info, infoPaused = infoPaused,
                column = Box(columnStart, 0f, end, h), options = options, optionsPaused = options(infoPaused), seek = seek, elapsed = elapsed,
                remaining = remaining, status = status, statusAlone = statusAlone, transport = transport,
                volume = volume, head = head, lyrics = lyrics, lyricsCut = if (beside) lyrics.height else (list - lyrics.top).coerceAtLeast(0f),
                optionsLow = if (beside) options.top else maxOf(options.top, actionTop),
                corner = corner, queue = queue, headed = if (beside) 0f else 1f,
                heart = if (heartApart) Box(heartEnd - dp(HEART_DP), info.centerY - dp(HEART_DP) / 2f, heartEnd, info.centerY + dp(HEART_DP) / 2f) else null,
                full = full, melt = melt,
            )
        }

        private fun square(centerX: Float, top: Float, size: Float) = Box(centerX - size / 2f, top, centerX + size / 2f, top + size)

        /** The card player: free beside its cover and the small buttons, what the big ones keep free without shuffle and repeat, and its paused cover's part. */
        private const val CARD_COVER_SIDE_DP = 25f
        private const val CARD_ACTIONS_INSET_DP = 40f
        private const val CARD_NO_MODES = 0.14f
        private const val CARD_PAUSED = 0.92f

        /** Where the middle line is, with something at the start. */
        const val CENTRE = 0.45f

        /** The bar over the page, and the lower one of a window under [TALL_ENOUGH_DP] high. */
        private const val BAR_DP = 60f
        private const val BAR_LOW_DP = 56f
        private const val TALL_ENOUGH_DP = 441f

        /** Free at either side of the rows of buttons, and before a cover at the start. */
        private const val MARGIN = 0.03f
        private const val COVER_START = 0.045f

        /** The title and the artist's part of their column. */
        private const val WORDS = 0.85f

        /** The larger cover: its part of an upright phone's width, and how much more than usual it is elsewhere. */
        private const val LARGE_COVER = 0.92f
        private const val LARGER = 1.2f

        /** Free over the larger cover and under its artist, unless the usual cover has less. */
        private const val LARGE_COVER_CLEAR_DP = 12f

        /**
         * The full cover: how high it is for its width, which part of it is all there before it melts, and where it ends beside the buttons
         * and begins beside the queue (and how long it takes to be all there), as parts of the window's width. With less height than this it is not there.
         */
        private const val FULL_HEIGHT = 1.14f
        private const val FULL_SOLID = 0.62f
        private const val FULL_SOLID_BESIDE = 0.66f
        private const val FULL_BESIDE = 0.51f
        private const val FULL_BESIDE_QUEUE = 0.4f
        private const val FULL_START = 0.14f
        private const val FULL_LEAST_DP = 200f

        /** Its title is this far over the first row; the heart beside it, as large to touch as any button, ends over the seek bar's end. */
        private const val TITLE_OVER_DP = 14f
        private const val HEART_DP = 48f
        private const val HEART_OVER_DP = 14f

        /** The paused cover is no smaller; and one with less room than this is not there at all. */
        private const val SMALLEST_DP = 136f
        private const val LEAST_DP = 48f

        private const val OPTIONS_DP = 62f
        private const val SEEK_DP = 32f

        /** The seek bar's line starts and ends this far inside its row, over the times' ends. */
        const val SEEK_SIDE_DP = 18f

        /** With the status line between them the times and it take a touch down to here, in the empty edge of the big buttons' row. */
        private const val TIMES_OVER_DP = 16f

        /**
         * The times' height with the status line in a row under them; that row's own height, all of it for a finger; and how far it reaches
         * into the empty edge of the big buttons' row.
         */
        private const val TIMES_DP = 22f
        private const val STATUS_DP = 40f
        private const val STATUS_OVER_DP = 12f

        private const val VOLUME_DP = 40f
        private const val VOLUME_UNDER_DP = 4f

        /** The lyrics and the queue end this far over the seek bar. */
        private const val PANEL_OVER_SEEK_DP = 42f

        /** The row over the lyrics: its cover, and what is before it. */
        const val HEAD_COVER_DP = 52f
        const val HEAD_SIDE_DP = 24f

        /** The cover over the title, beside the lyrics: at most this large, no smaller than this part of it, this far from what is around. */
        private const val CORNER_DP = 112f
        private const val CORNER_LEAST = 0.6f
        private const val CORNER_GAP_DP = 16f
    }
}
