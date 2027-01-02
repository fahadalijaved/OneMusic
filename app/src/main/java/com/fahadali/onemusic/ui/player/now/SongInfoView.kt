package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.TouchDelegate
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors

/**
 * Now Playing's title and artist, centred under the cover, or at the start over the buttons with a full one ([lean]). Lines too long for their place run by for as long as they show. The title
 * leads to the song's album and the artist to their page, where it has them ([setLinks]).
 */
class SongInfoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val title: TextView
    private val artist: TextView

    /** The song shown. */
    var song: InfoSong? = null
        private set

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_song_info, this, true)
        title = findViewById(R.id.info_title)
        artist = findViewById(R.id.info_artist)
    }

    /** Another song's words are there at once. */
    fun show(song: InfoSong?) {
        this.song = song
        put(title, song?.title.orEmpty())
        put(artist, song?.artist.orEmpty())
        val runs = ValueAnimator.areAnimatorsEnabled()
        title.isSelected = runs
        artist.isSelected = runs
    }

    private val ownArtistFace by lazy { artist.typeface }

    /** The card player's weights: a bold title and a semi-bold artist; else the title as [rounded] has it. */
    fun setWeights(card: Boolean, rounded: Boolean) {
        val own = ownArtistFace
        title.typeface = OneUiFont.of(if (card || rounded) OneUiFont.BOLD else OneUiFont.REGULAR)
        artist.typeface = if (card) OneUiFont.of(OneUiFont.SEMI_BOLD) else own
    }

    /** How far the lines have gone from the middle to the start (0..1). */
    var lean = 0f
        set(value) {
            if (field == value) return
            field = value
            leanLines()
        }

    private fun leanLines() {
        val way = if (layoutDirection == LAYOUT_DIRECTION_RTL) 1f else -1f
        for (line in listOf(title, artist)) line.translationX = way * lean * (width - line.width) / 2f
    }

    /** Only what is new: the same words set again would start a long title's run from its beginning. */
    private fun put(line: TextView, words: String) {
        if (line.text.toString() != words) line.text = words
    }

    /** Taps on the title and the artist (null: that line leads nowhere, and is plain text). */
    fun setLinks(title: OnClickListener?, artist: OnClickListener?) {
        link(this.title, title)
        link(this.artist, artist)
    }

    private fun link(line: TextView, listener: OnClickListener?) {
        line.background = if (listener == null) null else line.background ?: ThemeColors.roundedRipple(context, LINK_RADIUS_DP)
        line.setOnClickListener(listener)
        line.isClickable = listener != null
    }

    fun setColor(color: Int, artistColor: Int = color) {
        title.setTextColor(color)
        artist.setTextColor(artistColor)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        leanLines()
        // The artist is a low line: what is free under it is its to touch too, across the whole width.
        if (changed || touchDelegate == null) touchDelegate = TouchDelegate(Rect(0, artist.top, width, height), artist)
    }

    private companion object {
        const val LINK_RADIUS_DP = 10f
    }
}
