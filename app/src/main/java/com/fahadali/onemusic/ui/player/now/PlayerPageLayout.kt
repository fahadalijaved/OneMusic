package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.content.res.Configuration
import android.util.AttributeSet
import android.util.SparseArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.fahadali.onemusic.ui.common.OneUiFont
import androidx.core.graphics.Insets
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.R

/**
 * Now Playing's page: it works out where everything stands ([PlayerPlaces]) and puts it there, in the window as it is. On a large screen
 * the queue opens and closes at its start ([queueShare]) and all the rest moves over for it, laid out anew for each frame of that.
 */
class PlayerPageLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : PlacedLayout(context, attrs) {

    /** What the system's bars take of the window's sides. */
    var insets: Insets = Insets.NONE
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** The volume bar has its room (a phone held sideways has none). */
    var withVolume = true
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    private var buttons: List<PlayerAction>? = null
    private var rounded = false
    private var withStatus = true
    private var withProgress = true
    private var largeCover = false
    private var fullCover = false

    /** The heart stands beside the title, not among the small buttons: the full cover has it there. */
    private var heartApart = false
    private val heartInRow by lazy { part(R.id.np_favourite).layoutParams }
    private var order: List<PlayerRow> = PlayerRow.entries

    /** The preview and the real player use the same controls and sizing rules. */
    fun applyControls(settings: SettingsStore, dark: Boolean = true) {
        val newStyle = settings[Keys.PLAYER_ROUNDED]
        if (rounded != newStyle) {
            rounded = newStyle
            val face = OneUiFont.of(if (rounded) OneUiFont.BOLD else OneUiFont.REGULAR)
            (part(R.id.info_title) as TextView).typeface = face
            (part(R.id.np_head_title) as TextView).typeface = face
            val background = if (rounded) R.drawable.player_transport_button else R.drawable.player_button
            for (id in listOf(R.id.np_previous, R.id.np_play, R.id.np_next)) {
                val button = part(id)
                button.setBackgroundResource(background)
                PlayerButton.shade(button, dark)
            }
        }
        val selected = PlayerAction.buttons(settings)
        val options = part(R.id.np_options) as LinearLayout
        val apart = settings[Keys.PLAYER_FULL_COVER] && settings[Keys.PLAYER_TITLE] && settings[Keys.PLAYER_ACTIONS] && PlayerAction.FAVOURITE in selected
        if (apart != heartApart) moveHeart(apart, options)
        if (selected != buttons) {
            for (action in PlayerAction.entries) part(action.id).isVisible = action in selected
            for (action in selected) if (!apart || action != PlayerAction.FAVOURITE) options.bringChildToFront(part(action.id))
            buttons = selected
        }
        options.isVisible = settings[Keys.PLAYER_ACTIONS] && selected.any { !apart || it != PlayerAction.FAVOURITE }
        val rows = PlayerRow.ordered(settings[Keys.PLAYER_ORDER]).filter {
            when (it) {
                PlayerRow.ACTIONS -> options.isVisible
                PlayerRow.PROGRESS, PlayerRow.INFO -> true // Always reserve a position for errors.
                else -> settings[it.setting]
            }
        }
        if (withProgress != settings[Keys.PLAYER_PROGRESS]) {
            withProgress = settings[Keys.PLAYER_PROGRESS]
            requestLayout()
        }
        if (largeCover != settings[Keys.PLAYER_LARGE_COVER]) {
            largeCover = settings[Keys.PLAYER_LARGE_COVER]
            requestLayout()
        }
        if (fullCover != settings[Keys.PLAYER_FULL_COVER]) {
            fullCover = settings[Keys.PLAYER_FULL_COVER]
            requestLayout()
        }
        part(R.id.np_info).isVisible = settings[Keys.PLAYER_TITLE]
        part(R.id.np_transport).isVisible = settings[Keys.PLAYER_PLAYBACK]
        part(R.id.np_seek).isVisible = withProgress
        part(R.id.np_elapsed).isVisible = withProgress
        part(R.id.np_remaining).isVisible = withProgress
        if (rows != order) {
            order = rows
            requestLayout()
        }
        withVolume = resources.getBoolean(R.bool.now_playing_volume) && settings[Keys.PLAYER_VOLUME]
        part(R.id.np_volume).isVisible = withVolume
        part(R.id.np_shuffle).isVisible = settings[Keys.PLAYER_MODES]
        part(R.id.np_repeat).isVisible = settings[Keys.PLAYER_MODES]
        part(R.id.np_switch_slot).isVisible = settings[Keys.PLAYER_VIDEO]
    }

    private fun moveHeart(apart: Boolean, options: LinearLayout) {
        val heart = part(R.id.np_favourite)
        val row = heartInRow
        (heart.parent as ViewGroup).removeView(heart)
        // Over the lyrics and the row with the song's name: it goes up there with that.
        if (apart) addView(heart, indexOfChild(part(R.id.np_controls))) else options.addView(heart, row)
        heart.translationY = 0f
        heart.alpha = 1f
        head.updatePaddingRelative(end = resources.getDimensionPixelSize(R.dimen.now_playing_side) + if (apart) (BUTTON_DP * density).toInt() else 0)
        heartApart = apart
        buttons = null
        requestLayout()
    }

    /** How much of the full cover there is, where it is chosen: 0 for a song without a cover or with its video on, whose place is the usual one. */
    var fullShare = 0f
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    fun showStatus(show: Boolean) {
        if (withStatus == show) return
        withStatus = show
        part(R.id.np_status).isVisible = show
        requestLayout()
    }

    /** How far the queue stands open at a large screen's start: 0 not at all, 1 all of it. */
    var queueShare = 0f
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** Where everything stands now; null before the first layout. */
    var places: PlayerPlaces? = null
        private set

    /** Everything has its place: what is moved or drawn from it can follow. */
    var onPlaced: ((PlayerPlaces) -> Unit)? = null

    /** The queue has a place of its own beside the player here. */
    val large: Boolean get() = resources.configuration.smallestScreenWidthDp >= PageWindow.LARGE

    private val density = resources.displayMetrics.density

    /** Under the artist there is room that is only to touch: it takes none of the page. */
    private val spare = resources.getDimension(R.dimen.now_playing_artist_touch)
    private lateinit var art: CoverArea
    private lateinit var bar: PlacedLayout
    private lateinit var controls: PlacedLayout
    private lateinit var info: View
    private lateinit var head: View

    override fun onFinishInflate() {
        super.onFinishInflate()
        art = findViewById(R.id.np_art_area)
        bar = findViewById(R.id.np_bar)
        controls = findViewById(R.id.np_controls)
        info = findViewById(R.id.np_info)
        head = findViewById(R.id.np_head)
        val options = findViewById<LinearLayout>(R.id.np_options)
        for (action in PlayerAction.entries) {
            val button = LayoutInflater.from(context).inflate(R.layout.player_action, options, false) as PlayerButton
            button.id = action.id
            button.contentDescription = context.getString(action.title)
            button.setImageResource(action.icon)
            options.addView(button)
        }
    }

    /** The page's parts, looked up once: it is laid out for each frame as the queue comes and goes. */
    private val parts = SparseArray<View>()

    private fun part(id: Int): View = parts[id] ?: findViewById<View>(id).also { parts.put(id, it) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val config = resources.configuration
        val window = PageWindow(
            width.toFloat(), height.toFloat(), density, config.smallestScreenWidthDp, config.orientation == Configuration.ORIENTATION_LANDSCAPE,
            insets.left.toFloat(), insets.top.toFloat(), insets.right.toFloat(), insets.bottom.toFloat(), layoutDirection == LAYOUT_DIRECTION_RTL,
        )
        val anyWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST)
        val anyHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        info.measure(anyWidth, anyHeight)
        head.measure(anyWidth, anyHeight)
        fun of(queueOpen: Boolean, full: Boolean) = PlayerPlaces.of(window, if (PlayerRow.TITLE in order) info.measuredHeight - spare else 0f, head.measuredHeight.toFloat(), queueOpen, withVolume, withStatus, order, withProgress, largeCover, full, heartApart)
        fun of(queueOpen: Boolean): PlayerPlaces = when {
            !fullCover || fullShare <= 0f -> of(queueOpen, full = false)
            fullShare >= 1f -> of(queueOpen, full = true)
            else -> of(queueOpen, full = false).toward(of(queueOpen, full = true), fullShare)
        }
        val alone = of(queueOpen = false)
        val now = if (window.large && queueShare > 0f) alone.toward(of(queueOpen = true), queueShare) else alone
        places = now
        place(now, window)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun place(at: PlayerPlaces, window: PageWindow) {
        val page = Box(0f, 0f, window.width, window.height)
        fun put(id: Int, box: Box?) = put(part(id), box)
        put(art, page)
        art.put(part(R.id.np_art_box), at.cover)
        art.put(part(R.id.np_art_side), at.cover)
        put(info, at.info.copy(bottom = at.info.bottom + spare))
        (info as SongInfoView).lean = at.full
        put(head, at.head)
        if (heartApart) put(R.id.np_favourite, at.heart)
        put(R.id.np_lyrics_slot, at.lyrics)
        put(R.id.np_queue_slot, at.queue)
        // The cover's page, as high as the cover: what taps after a first one are read from.
        put(R.id.np_art_slot, at.touch)

        val top = minOf(at.options.top, at.optionsPaused.top, at.seek.top, at.status.top, at.transport.top, at.volume?.top ?: Float.MAX_VALUE)
        val area = Box(at.column.left, top, at.column.right, window.height)
        put(controls, area)
        fun within(id: Int, box: Box?) = controls.put(part(id), box, area.left, area.top)
        within(R.id.np_options, at.options)
        within(R.id.np_seek, at.seek)
        within(R.id.np_elapsed, at.elapsed)
        within(R.id.np_remaining, at.remaining)
        within(R.id.np_status, at.status)
        within(R.id.np_transport, at.transport)
        within(R.id.np_volume, at.volume)
        fun dp(value: Float) = value * density
        val time = part(R.id.np_scrub_time)
        time.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        // With no action buttons above the slider the live time replaces its labels instead.
        val timeEnd = if (at.actionsAboveSeek) at.seek.top - dp(TIME_OVER_SEEK_DP) else at.elapsed.top + time.measuredHeight
        within(R.id.np_scrub_time, Box(at.seek.left, timeEnd - time.measuredHeight, at.seek.left + dp(TIME_WIDTH_DP), timeEnd))
        val hint = part(R.id.np_scrub_hint)
        val across = at.seek.width
        hint.measure(MeasureSpec.makeMeasureSpec(across.toInt(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val hintEnd = at.seek.top - dp(HINT_OVER_SEEK_DP)
        put(hint, Box(at.seek.centerX - hint.measuredWidth / 2f, hintEnd - hint.measuredHeight, at.seek.centerX + hint.measuredWidth / 2f, hintEnd))
        // From the heart up, which stands in the middle of its row.
        val heart = at.heart
        val heartsEnd = if (heart != null) heart.centerY else at.options.bottom - dp(HEARTS_UNDER_DP)
        val reach = at.options.width / 2f
        val heartsAt = heart?.centerX ?: at.options.centerX
        put(R.id.np_hearts, Box(heartsAt - reach, heartsEnd - dp(HEARTS_DP), heartsAt + reach, heartsEnd))

        placeBar(at, window.rtl)
    }

    /** Close at the start, by it who else listens while there is a session, sound and More at the end, and between them the Song / Video switch, in the middle of the title's column. */
    private fun placeBar(at: PlayerPlaces, rtl: Boolean) {
        put(bar, at.bar)
        val button = BUTTON_DP * density
        val side = BAR_SIDE_DP * density
        val top = at.bar.top + (at.bar.height - button) / 2f
        fun fromStart(n: Float) = Box(at.bar.left + side + n * button, top, at.bar.left + side + (n + 1) * button, top + button)
        fun fromEnd(n: Float) = Box(at.bar.right - side - (n + 1) * button, top, at.bar.right - side - n * button, top + button)
        fun start(n: Float) = if (rtl) fromEnd(n) else fromStart(n)
        fun end(n: Float) = if (rtl) fromStart(n) else fromEnd(n)
        fun within(id: Int, box: Box) = bar.put(part(id), box, at.bar.left, at.bar.top)
        val close = start(0f)
        val more = end(0f)
        val sound = end(1f)
        within(R.id.np_close, close)
        within(R.id.np_more, more)
        within(R.id.np_sound, sound)
        val party = start(1f)
        val listening = part(R.id.np_party).visibility == View.VISIBLE
        within(R.id.np_party, party)
        within(R.id.np_plate_start, if (listening) Box(minOf(close.left, party.left), top, maxOf(close.right, party.right), top + button) else close)
        within(R.id.np_plate_end, Box(minOf(more.left, sound.left), top, maxOf(more.right, sound.right), top + button))
        val middle = at.column.centerX
        val first = if (listening) party else close
        val room = if (rtl) minOf(first.left - middle, middle - sound.right) else minOf(middle - first.right, sound.left - middle)
        within(R.id.np_switch_slot, Box(middle - room, at.bar.top, middle + room, at.bar.bottom))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        places?.let { onPlaced?.invoke(it) }
    }

    private companion object {
        const val BUTTON_DP = 48f
        const val BAR_SIDE_DP = 4f

        /** One UI's own: the time over the finger and the word about the speed, over the seek bar's row. */
        const val TIME_OVER_SEEK_DP = 24f
        const val TIME_WIDTH_DP = 100f
        const val HINT_OVER_SEEK_DP = 96f

        /** The hearts rise in a field this high, which ends this far over the small buttons' lower edge. */
        const val HEARTS_DP = 214f
        const val HEARTS_UNDER_DP = 25f
    }
}
