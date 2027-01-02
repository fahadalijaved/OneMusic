package com.fahadali.onemusic.ui.settings

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.view.descendants
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.now.PlayerPageLayout
import com.fahadali.onemusic.ui.player.now.PlayerRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class PlayerSettingsTest {
    @Test fun cover() = checkSettings()

    @Test
    @Config(qualifiers = "w411dp-h960dp-port-night-420dpi")
    fun coverDark() = checkSettings()

    @Test
    @Config(qualifiers = "w841dp-h701dp-land-night-420dpi")
    fun unfoldedDark() = checkSettings()

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun unfolded() = checkSettings()

    @Test
    @Config(qualifiers = Screens.PHONE_NIGHT)
    fun buttonEditorFollowsConnectedBudsInDarkMode() {
        Screens.prepare()
        val settings = Screens.app().graph.settings
        settings[Keys.PLAYER_SHORTCUTS] = listOf("favourite", "queue", "output", "add", "settings")
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.PLAYER)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(500)
                val fragment = a.supportFragmentManager.findFragmentById(R.id.settings_page) as SettingsFragment
                fragment.listView.scrollBy(0, a.resources.displayMetrics.heightPixels / 2)
                Screens.settle(400)
                val row = fragment.listView.descendants.filterIsInstance<PlayerShortcutsView>().single()
                val playlist = row.getChildAt(3) as android.widget.ImageView
                assertEquals(dev.oneuiproject.oneui.R.drawable.ic_oui_list_add, shadowOf(playlist.drawable).createdFromResId)
                assertEquals(a.getString(R.string.player_add_button), row.getChildAt(5).contentDescription)
                val audio = shadowOf(a.getSystemService(AudioManager::class.java))
                val buds = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
                val port = ReflectionHelpers.getField<Any>(buds, "mPort")
                ReflectionHelpers.setField(port, "mName", "Sam’s Buds4 Pro")
                val phone = a.getString(R.string.output_button, a.getString(R.string.output_phone))
                assertEquals(phone, row.getChildAt(2).contentDescription)
                audio.addOutputDevice(buds, true)
                Screens.settle(300)
                val connected = a.getString(R.string.output_button, "Sam’s Buds4 Pro")
                assertEquals(connected, row.getChildAt(2).contentDescription)
                val output = row.getChildAt(2) as android.widget.ImageView
                assertEquals(R.drawable.ic_output_buds4, shadowOf(output.drawable).createdFromResId)
                if (System.getProperty("screens.out") != null) Screens.shot(a, "player-shortcuts")
                audio.removeOutputDevice(buds, true)
                Screens.settle(300)
                assertEquals(phone, row.getChildAt(2).contentDescription)
            }
        }
    }

    @Test
    fun buttonsCanSwapMoveToTheMenuAndComeBack() {
        Screens.prepare()
        val settings = Screens.app().graph.settings
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.PLAYER)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(500)
                val fragment = a.supportFragmentManager.findFragmentById(R.id.settings_page) as SettingsFragment
                fragment.listView.scrollBy(0, a.resources.displayMetrics.heightPixels / 2)
                Screens.settle(400)
                val row = fragment.listView.descendants.filterIsInstance<PlayerShortcutsView>().single()
                val density = row.resources.displayMetrics.density
                assertEquals(80f, row.height / density, 0.5f)
                assertEquals(48f, row.getChildAt(0).width / density, 0.5f)
                assertEquals(16f, row.getChildAt(0).left / density, 0.5f)
                if (System.getProperty("screens.out") != null) Screens.shot(a, "player-shortcuts")
                fun drag(from: Int, to: Int, cancel: Boolean = false) {
                    val down = SystemClock.uptimeMillis()
                    val start = row.getChildAt(from)
                    val end = row.getChildAt(to)
                    fun touch(action: Int, fraction: Float) {
                        val x = start.left + start.width / 2f + (end.left - start.left) * fraction
                        // Once captured, a diagonal gesture must still stay on the same horizontal track.
                        val y = row.height / 2f + if (fraction > 0.5f) row.height else 0
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                        row.dispatchTouchEvent(event)
                        event.recycle()
                        Screens.stepFrames(2)
                    }
                    touch(MotionEvent.ACTION_DOWN, 0f)
                    touch(MotionEvent.ACTION_MOVE, 0.15f)
                    touch(MotionEvent.ACTION_MOVE, 0.97f)
                    assertTrue("follows the finger", kotlin.math.abs(start.translationX) > start.width)
                    Screens.settle(160)
                    assertEquals("stays level", 0f, start.translationY, 0f)
                    assertEquals("keeps its size", 1f, start.scaleX, 0f)
                    assertEquals(1f, start.scaleY, 0f)
                    assertTrue("neighbours make room", kotlin.math.abs(end.translationX) > end.width * 0.9f)
                    touch(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, 1f)
                    Screens.settle(250)
                    assertEquals(0f, start.translationX, 0.01f)
                }
                drag(0, 3, cancel = true)
                assertEquals("queue", settings[Keys.PLAYER_SHORTCUTS].first())
                drag(0, 3)
                assertEquals(listOf("lyrics", "favourite", "output", "queue", "add"), settings[Keys.PLAYER_SHORTCUTS])
                drag(3, 0)
                assertEquals("queue", settings[Keys.PLAYER_SHORTCUTS].first())
                fun select(index: Int, title: Int) {
                    assertTrue(row.getChildAt(index).performClick())
                    Screens.settle(300)
                    val list = (ShadowDialog.getLatestDialog() as AlertDialog).listView
                    val at = (0 until list.count).first { list.adapter.getItem(it).toString() == a.getString(title) }
                    shadowOf(list).performItemClick(at)
                    Screens.settle(300)
                }
                select(0, R.string.now_playing_lyrics)
                assertEquals(listOf("lyrics", "queue", "favourite", "output", "add"), settings[Keys.PLAYER_SHORTCUTS])
                select(1, R.string.menu_details)
                assertEquals("details", settings[Keys.PLAYER_SHORTCUTS][1])
                select(1, R.string.player_move_menu)
                assertEquals(4, settings[Keys.PLAYER_SHORTCUTS].size)
                assertTrue("details" !in settings[Keys.PLAYER_MENU_HIDDEN])
                select(4, R.string.mini_player_queue)
                assertEquals("queue", settings[Keys.PLAYER_SHORTCUTS].last())
                select(5, R.string.menu_sleep_timer)
                assertEquals(6, settings[Keys.PLAYER_SHORTCUTS].size)
                assertEquals(6, row.childCount)
                assertEquals("timer", settings[Keys.PLAYER_SHORTCUTS].last())
                drag(5, 0)
                assertEquals("timer", settings[Keys.PLAYER_SHORTCUTS].first())
                repeat(5) { select(1, R.string.player_move_menu) }
                assertEquals(listOf("timer"), settings[Keys.PLAYER_SHORTCUTS])
                assertTrue(row.getChildAt(0).performClick())
                Screens.settle(300)
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                val options = dialog.listView.adapter
                assertTrue((0 until options.count).none { options.getItem(it).toString() == a.getString(R.string.player_move_menu) })
                dialog.dismiss()
                assertTrue(Keys.PLAYER_SHORTCUTS.name in settings.export())
            }
        }
    }

    private fun dragDown(order: PlayerOrderView, index: Int) {
        val first = requireNotNull(order.findViewHolderForAdapterPosition(index)).itemView
        val handle = first.findViewById<View>(R.id.lyrics_sources_handle)
        val x = handle.x + handle.width / 2f
        val start = first.y + first.height / 2f
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            order.dispatchTouchEvent(event)
            event.recycle()
            Screens.stepFrames(2)
        }
        touch(MotionEvent.ACTION_DOWN, start)
        for (step in 1..13) touch(MotionEvent.ACTION_MOVE, start + first.height * step / 10f)
        touch(MotionEvent.ACTION_UP, start + first.height * 1.3f)
        // Frames, not time: a busy machine gets through fewer of them, and the next row is taken before this one is in its place.
        Screens.stepFrames(30)
        Screens.settle(100)
    }

    private fun checkSettings() {
        Screens.prepare()
        val settings = Screens.app().graph.settings
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.PLAYER)).use { scenario ->
            scenario.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                val fragment = a.supportFragmentManager.findFragmentById(R.id.settings_page) as SettingsFragment
                assertEquals(a.getString(R.string.settings_group_player), a.getString(a.page.titleRes))
                assertTrue(fragment.findPreference<Preference>("customise_player") == null)
                val more = requireNotNull(fragment.findPreference<Preference>("lyrics")?.parent)
                val mini = requireNotNull(fragment.findPreference<Preference>("mini_now_bar")?.parent)
                assertEquals(listOf("mini_now_bar", "mini_light", "bar_matches_song"), (0 until mini.preferenceCount).map { mini.getPreference(it).key })
                val style = requireNotNull(fragment.findPreference<TwoStatePreference>("mini_now_bar"))
                assertTrue(!style.isChecked)
                style.performClick()
                assertTrue(settings[Keys.MINI_NOW_BAR])
                style.performClick()
                assertTrue(!settings[Keys.MINI_NOW_BAR])
                assertEquals(listOf("lyrics", "lock_screen"), (0 until more.preferenceCount).map { more.getPreference(it).key })
                assertTrue(more.order > requireNotNull(fragment.findPreference<Preference>("player_gestures")?.parent).order)
                val layout = requireNotNull(fragment.findPreference<Preference>("player_order")?.parent)
                assertEquals(1, layout.preferenceCount)
                val controls = requireNotNull(fragment.findPreference<Preference>("player_modes")?.parent)
                assertEquals(a.getString(R.string.player_controls), controls.title)
                assertEquals(listOf("player_rounded", "player_menu", "player_modes", "player_video"), (0 until controls.preferenceCount).map { controls.getPreference(it).key })
                val preview = a.findViewById<PlayerPageLayout>(R.id.np_column)
                assertTrue(preview.width > 0 && preview.height > 0)
                val larger = requireNotNull(fragment.findPreference<TwoStatePreference>("player_large_cover"))
                assertFalse(larger.isChecked)
                val usual = preview.places!!.cover.width
                larger.performClick()
                Screens.settle(250)
                assertTrue("the preview shows it at once", preview.places!!.cover.width > usual)
                val full = requireNotNull(fragment.findPreference<TwoStatePreference>("player_full_cover"))
                assertFalse(full.isChecked)
                full.performClick()
                Screens.settle(250)
                assertTrue("one or the other", full.isChecked && !larger.isChecked)
                assertEquals(1f, preview.places!!.full, 0f)
                assertTrue(preview.places!!.let { it.cover.left <= 0f && it.cover.right >= it.melt.gone.right })
                if (System.getProperty("screens.out") != null) Screens.shot(a, "customise-player-full")
                larger.performClick()
                Screens.settle(250)
                assertTrue(larger.isChecked && !full.isChecked)
                assertEquals(0f, preview.places!!.full, 0f)
                val rounded = requireNotNull(fragment.findPreference<TwoStatePreference>("player_rounded"))
                assertTrue(!rounded.isChecked)
                rounded.performClick()
                Screens.settle(250)
                assertEquals(700, preview.findViewById<android.widget.TextView>(R.id.info_title).typeface.weight)
                val order = a.findViewById<ViewGroup>(R.id.settings_page).descendants.filterIsInstance<PlayerOrderView>().single()
                assertTrue(preview.places!!.options.top < preview.places!!.seek.top)
                if (System.getProperty("screens.out") != null) Screens.shot(a, "customise-player-order")
                for (i in 1..3) dragDown(order, i)
                assertEquals(listOf("title", "progress", "info", "playback", "actions", "volume"), settings[Keys.PLAYER_ORDER])
                for (on in listOf(true, false)) {
                    if (!on) for (index in PlayerRow.entries.indices) {
                        val item = requireNotNull(order.findViewHolderForAdapterPosition(index)).itemView
                        assertTrue(item.performClick())
                    }
                    if (!on) for (key in Keys.playerSwitches) {
                        val row = requireNotNull(fragment.findPreference<TwoStatePreference>(key.name))
                        assertTrue(row.isChecked)
                        row.performClick()
                    }
                    Screens.settle(300)
                    assertEquals(on, preview.withVolume)
                    if (on) assertTrue(preview.places!!.options.top >= preview.places!!.transport.bottom - 1f)
                    for (id in listOf(R.id.np_options, R.id.np_transport, R.id.np_seek, R.id.np_elapsed, R.id.np_remaining, R.id.np_info, R.id.np_shuffle, R.id.np_repeat, R.id.np_switch_slot, R.id.np_status)) {
                        assertEquals(on, preview.findViewById<View>(id).visibility == View.VISIBLE)
                    }
                    if (System.getProperty("screens.out") != null) Screens.shot(a, "customise-player-$on")
                }
                if (System.getProperty("screens.out") != null) {
                    fragment.listView.scrollBy(0, preview.height)
                    Screens.settle(300)
                    Screens.shot(a, "customise-player-cards")
                    fragment.listView.scrollToPosition(fragment.listView.adapter!!.itemCount - 1)
                    Screens.settle(300)
                    Screens.shot(a, "player-more-options")
                    fragment.listView.scrollToPosition(0)
                    Screens.settle(300)
                }
                val backup = settings.export()
                assertTrue(Keys.PLAYER_ORDER.name in backup)
                for (key in Keys.playerOptions - Keys.PLAYER_FAVOURITE) {
                    assertTrue(key.name, key.name in backup)
                    assertEquals(key.name, key == Keys.PLAYER_ROUNDED || key == Keys.PLAYER_LARGE_COVER, settings[key])
                }
            }
            scenario.recreate()
            scenario.onActivity { a ->
                Screens.settle(300)
                assertEquals(View.GONE, a.findViewById<View>(R.id.np_volume).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.np_transport).visibility)
                assertEquals(PlayerRow.TITLE, PlayerRow.ordered(settings[Keys.PLAYER_ORDER]).first())
            }
        }
    }
}
