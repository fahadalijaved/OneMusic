package com.fahadali.onemusic.ui.library

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.SubPages
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * A song's Details, as One UI 9.5's music app shows them: its cover with its name and artist, and under them (beside them in a wide, low
 * window) what is known about it, each thing over its value. Only what is known is there. A card of YouTube Music has the same page.
 */
class SongDetailsActivity : SubPageActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_song_details)
        findViewById<ToolbarLayout>(R.id.details_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (opensWindow) showNavigationButtonAsBack = false
        }
        val res = resources
        Artwork.styleBox(findViewById(R.id.details_cover_box), res.getDimension(R.dimen.details_cover_radius), res.getDimensionPixelSize(R.dimen.art_outline))
        Artwork.load(findViewById(R.id.details_cover), intent.getStringExtra(EXTRA_COVER))
        findViewById<TextView>(R.id.details_title).text = intent.getStringExtra(EXTRA_TITLE)
        findViewById<TextView>(R.id.details_artist).run {
            text = intent.getStringExtra(EXTRA_ARTIST)
            isVisible = !text.isNullOrBlank()
        }
        fill(findViewById(R.id.details_rows), intent.getIntArrayExtra(EXTRA_LABELS) ?: IntArray(0), intent.getStringArrayExtra(EXTRA_VALUES).orEmpty())
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.details_scroll)) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        place()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        place()
    }

    private fun fill(rows: LinearLayout, labels: IntArray, values: Array<out String>) {
        val inflater = LayoutInflater.from(this)
        labels.zip(values).forEachIndexed { i, (label, value) ->
            val row = inflater.inflate(R.layout.item_song_detail, rows, false)
            row.findViewById<TextView>(R.id.detail_label).setText(label)
            row.findViewById<TextView>(R.id.detail_value).text = value
            row.findViewById<View>(R.id.detail_rule).isVisible = i < labels.lastIndex
            rows.addView(row)
        }
    }

    /** The cover over the rows, or beside them (45 to 55) where the window is wider than it is high. */
    private fun place() {
        val now = resources.configuration
        val beside = now.screenWidthDp > now.screenHeightDp
        findViewById<LinearLayout>(R.id.details_page).orientation = if (beside) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fun part(id: Int, share: Float) = findViewById<View>(id).updateLayoutParams<LinearLayout.LayoutParams> {
            width = if (beside) 0 else ViewGroup.LayoutParams.MATCH_PARENT
            weight = if (beside) share else 0f
        }
        part(R.id.details_head, COVER_SHARE)
        part(R.id.details_rows, 1f - COVER_SHARE)
    }

    companion object {
        private const val EXTRA_TITLE = "com.fahadali.onemusic.extra.DETAILS_TITLE"
        private const val EXTRA_ARTIST = "com.fahadali.onemusic.extra.DETAILS_ARTIST"
        private const val EXTRA_COVER = "com.fahadali.onemusic.extra.DETAILS_COVER"
        private const val EXTRA_LABELS = "com.fahadali.onemusic.extra.DETAILS_LABELS"
        private const val EXTRA_VALUES = "com.fahadali.onemusic.extra.DETAILS_VALUES"
        private const val COVER_SHARE = 0.45f

        /** The page of what is called [title]: [facts] are what each thing is (a string's id) and what it is here; unknown ones are left out. */
        fun open(activity: Activity, title: String, artist: String, cover: String?, facts: List<Pair<Int, String?>>) {
            val known = facts.mapNotNull { (label, value) -> value?.takeIf { it.isNotBlank() }?.let { label to it } }
            val page = Intent(activity, SongDetailsActivity::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_ARTIST, artist)
                .putExtra(EXTRA_COVER, cover)
                .putExtra(EXTRA_LABELS, known.map { it.first }.toIntArray())
                .putExtra(EXTRA_VALUES, known.map { it.second }.toTypedArray())
            SubPages.open(activity, page, SubPages.Place.MIDDLE)
        }
    }
}
