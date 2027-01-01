package com.fahadali.onemusic.ui.player

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.now.NowPlayingPanel
import kotlinx.coroutines.launch

/**
 * The mini player's pill takes the playing song's colour from Now Playing's frost (Settings > Mini player matches the song), on every
 * page that has the two; a new song's colour crossfades in while the bar shows.
 */
object BarColour {

    fun follow(activity: AppCompatActivity, panel: NowPlayingPanel, bar: MiniPlayerView) {
        val settings = activity.graph.settings
        fun update() {
            val frost = panel.page.frostShown
            val palette = if (frost != null && settings[Keys.BAR_MATCHES_SONG]) {
                val text = ThemeColors.textPrimary(activity)
                BarTint.of(frost, CanvasBlur.night(activity), text, text)
            } else null
            bar.setSongTint(palette, animate = true)
        }
        panel.page.onFrost = { _, _ -> update() }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { settings.flow(Keys.MINI_LIGHT).collect { bar.lightOn = it } }
                launch { settings.flow(Keys.MINI_NOW_BAR).collect { bar.nowBar = it } }
                settings.flow(Keys.BAR_MATCHES_SONG).collect { update() }
            }
        }
        bar.nowBar = settings[Keys.MINI_NOW_BAR]
        update()
    }
}
