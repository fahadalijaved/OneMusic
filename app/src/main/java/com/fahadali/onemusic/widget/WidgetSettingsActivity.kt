package com.fahadali.onemusic.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.BundleCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.oneui95.AnswerPill
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.listening.ListeningBrief
import com.fahadali.onemusic.ui.settings.ChoicePreference
import com.fahadali.onemusic.ui.settings.RadioChoice
import com.fahadali.onemusic.ui.settings.SettingsPageFragment
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import dev.oneuiproject.oneui.layout.ToolbarLayout
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A widget's settings, opened by the launcher when the widget is added (Android 12 and later let it be skipped: the defaults apply) and
 * from its long-press Settings, as One UI 9.5's music widget has them: the widget as it will look stays at the top (sideways at the
 * left) while the options scroll, and Cancel and Done stand over the foot ([AnswerPill]). The widget on the home screen changes with Done;
 * leaving with changes asks what to do with them.
 */
class WidgetSettingsActivity : AppCompatActivity() {

    val widgetId: Int get() = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    val preview: WidgetPreview get() = findViewById(R.id.widget_preview)
    private val options get() = supportFragmentManager.findFragmentById(R.id.settings_page) as? WidgetSettingsFragment
    private var answers: AnswerPill? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // However the page is left: a launcher that was told anything else would take a new widget away again.
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        enableEdgeToEdge()
        setContentView(R.layout.activity_widget_settings)
        findViewById<ToolbarLayout>(R.id.widget_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        preview.widgetId = widgetId
        place()
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.settings_page, WidgetSettingsFragment()).commit()
        }
        onBackPressedDispatcher.addCallback(this) { leave() }
    }

    /** Cancel and Done, over the end of the options' [list]. */
    fun answerOver(list: ViewGroup) {
        answers = AnswerPill(findViewById(R.id.widget_frame), findViewById(R.id.widget_stage), list, R.string.queue_cancel, R.string.widget_settings_done, ::finish, ::done)
        ViewCompat.requestApplyInsets(findViewById(R.id.widget_stage))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        place()
        answers?.place()
    }

    /** The preview over the options, or on a screen that lies on its side beside them. */
    private fun place() {
        val sideways = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val all = ViewGroup.LayoutParams.MATCH_PARENT
        findViewById<LinearLayout>(R.id.widget_halves).orientation = if (sideways) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        preview.layoutParams =
            if (sideways) LinearLayout.LayoutParams(0, all, 1f) else LinearLayout.LayoutParams(all, resources.getDimensionPixelSize(R.dimen.widget_preview_height))
        findViewById<View>(R.id.settings_page).layoutParams =
            if (sideways) LinearLayout.LayoutParams(0, all, 1f)
            else LinearLayout.LayoutParams(all, 0, 1f).apply { topMargin = resources.getDimensionPixelSize(R.dimen.widget_options_gap) }
    }

    private fun leave() {
        if (options?.changed != true) return finish()
        OneDialog(this)
            .setMessage(R.string.edit_song_leave)
            .setNeutralButton(R.string.queue_cancel, null)
            .setNegativeButton(R.string.edit_song_discard) { _, _ -> finish() }
            .setPositiveButton(R.string.edit_song_save) { _, _ -> done() }
            .show()
    }

    private fun done() {
        options?.keep()
        finish()
    }

    companion object {
        fun intent(context: Context, widgetId: Int): Intent =
            Intent(context, WidgetSettingsActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    }
}

/** The options of [WidgetSettingsActivity]'s widget. What is chosen shows in the preview; the widget itself has it once it is [keep]t. */
class WidgetSettingsFragment : SettingsPageFragment() {

    private val page get() = requireActivity() as WidgetSettingsActivity
    private val widgetId: Int get() = page.widgetId

    /** The look as it is chosen now, and as the widget has it. */
    private lateinit var look: WidgetLook
    private lateinit var before: WidgetLook

    /** It is the playlist widget's page; which lists are picked for it now (null: it chooses by itself), and which the widget has. */
    private var lists = false

    /** It is the listening widget's page. */
    private var listening = false

    /** It is a 2x2 of the music widget, which can be all cover. */
    private var small = false
    private var picked: List<PlaylistTile>? = null
    private var pickedBefore: List<PlaylistTile>? = null

    private lateinit var opacity: OpacityPreference
    private var colourFrom: ChoicePreference? = null
    private var chosen: Preference? = null
    private var type: RadioChoice? = null

    private val otherLists get() = picked?.map { it.key } != pickedBefore?.map { it.key }
    val changed: Boolean get() = look != before || otherLists

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_widget)
        val ctx = requireContext()
        before = WidgetStore.look(ctx, widgetId)
        pickedBefore = WidgetStore.picked(ctx, widgetId)
        look = savedInstanceState?.let { BundleCompat.getSerializable(it, LOOK, WidgetLook::class.java) } ?: before
        picked = if (savedInstanceState != null) savedInstanceState.getString(LISTS)?.let(PlaylistTile::read) else pickedBefore
        lists = PlaylistWidgets.isOne(ctx, widgetId)
        listening = ListeningWidgets.isOne(ctx, widgetId)

        switch("background", look.background) { change(look.copy(background = it)) }
        opacity = requireNotNull(findPreference("opacity"))
        opacity.opacity = look.opacity
        opacity.onOpacity = { change(look.copy(opacity = it)) }
        choice("theme", WidgetLook.Theme.entries, look.theme, { themeLabel(it) }) { change(look.copy(theme = it)) }
        switch("colourful", look.colourful) { change(look.copy(colourful = it)) }
        requireNotNull(findPreference<WidgetShapePreference>("shape")).apply {
            shape = look.shape
            onShape = { change(look.copy(shape = it)) }
        }
        // Asked of the launcher, not of the preview: a page that is made again has none yet.
        val size = MusicWidgets.sizes(ctx, AppWidgetManager.getInstance(ctx), widgetId).first()
        requireNotNull(findPreference<PreferenceCategory>("group_shape")).isVisible = !lists && !listening && size.oneUi != 0 && size.form == WidgetForm.SMALL && WidgetShape.offered
        small = !lists && !listening && size.form == WidgetForm.SMALL
        switch("full_cover", look.fullCover) { change(look.copy(fullCover = it)) }
        requireNotNull(findPreference<Preference>("full_cover")).isVisible = small
        switch("cover", look.showCover) { change(look.copy(showCover = it)) }
        switch("shuffle", look.shuffle) { change(look.copy(shuffle = it)) }
        // The playlist widget has its own: which lists, and whose colour. The rest is the music widget's.
        val others = when {
            lists -> listOf("cover", "group_type", "group_look")
            listening -> listOf("colourful", "colour_from", "lists", "shuffle")
            else -> listOf("colour_from", "lists", "shuffle", "group_type", "group_look")
        }
        for (key in others) requireNotNull(findPreference<Preference>(key)).isVisible = false
        if (listening) chooseType()
        if (lists) {
            requireNotNull(findPreference<Preference>("colourful")).setSummary(R.string.widget_settings_colourful_lists_summary)
            colourFrom = choice("colour_from", WidgetLook.ColourFrom.entries, look.colourFrom, { colourLabel(it) }) { change(look.copy(colourFrom = it)) }
            chosen = requireNotNull(findPreference<Preference>("lists")).apply {
                setSummaryUpdatable(true)
                setOnPreferenceClickListener { chooseLists(); true }
            }
        }
        preferenceScreen.addBottomInset()
        showWhatCounts()
    }

    /** The listening widget's card: plain, or in the colours of the time of day. Its opacity and colours are a group of their own under that. */
    private fun chooseType() {
        type = RadioChoice(requireNotNull(findPreference<PreferenceCategory>("group_type")), listOf(BASIC, DYNAMIC)) {
            type?.mark(it)
            change(look.copy(colourful = it == DYNAMIC))
        }.apply {
            say({ if (it == DYNAMIC) R.string.widget_settings_type_dynamic else R.string.widget_settings_type_basic })
            mark(if (look.colourful) DYNAMIC else BASIC)
        }
        val group = requireNotNull(findPreference<PreferenceCategory>("group_look"))
        for (row in listOf(opacity, requireNotNull(findPreference<Preference>("theme")))) {
            preferenceScreen.removePreference(row)
            group.addPreference(row)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        page.answerOver(listView)
        refresh()
    }

    /** Folded or turned: the launcher has another size for the widget. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putSerializable(LOOK, look)
        outState.putString(LISTS, picked?.let(PlaylistTile::write))
    }

    /** The widget on the home screen takes what is chosen. */
    fun keep() {
        if (!changed) return
        val ctx = requireContext().applicationContext
        WidgetStore.saveLook(ctx, widgetId, look)
        if (otherLists) WidgetStore.setPicked(ctx, widgetId, picked)
        before = look
        pickedBefore = picked
        val ids = intArrayOf(widgetId)
        val lists = lists
        val listening = listening
        // Not this page's to end: it closes, and the widget is still drawn.
        ctx.graph.appScope.launch {
            when {
                lists -> PlaylistWidgets.update(ctx, ids)
                listening -> ListeningWidgets.update(ctx, ids)
                else -> MusicWidgets.update(ctx, ids)
            }
        }
    }

    private fun change(next: WidgetLook) {
        look = next
        showWhatCounts()
        refresh()
    }

    /** Without a card there is nothing to see through and nothing to colour. A 2x2 that is all cover has its card when there is no cover to show. */
    private fun showWhatCounts() {
        // About the blurred wallpaper, which a full cover hides.
        requireNotNull(findPreference<Preference>("caption")).isVisible = !(small && look.fullCover && look.showCover)
        requireNotNull(findPreference<Preference>("full_cover")).isEnabled = look.showCover
        opacity.isEnabled = look.background
        requireNotNull(findPreference<Preference>("colourful")).isEnabled = look.background
        requireNotNull(findPreference<Preference>("group_type")).isEnabled = look.background
        colourFrom?.isEnabled = look.background && look.colourful
    }

    private fun switch(key: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        requireNotNull(findPreference<TwoStatePreference>(key)).apply {
            isChecked = checked
            setOnPreferenceChangeListener { _, v ->
                onChange(v as Boolean)
                true
            }
        }
    }

    private fun <T : Enum<T>> choice(key: String, values: List<T>, now: T, label: (T) -> Int, onChange: (T) -> Unit): ChoicePreference =
        requireNotNull(findPreference<ChoicePreference>(key)).apply {
            offer(values.map { it.name }, values.map { getString(label(it)) }, now.name) { name ->
                show(name)
                onChange(values.first { it.name == name })
            }
        }

    private fun sayPicked(lists: List<PlaylistTile>) {
        chosen?.summary = when {
            lists.isEmpty() -> getString(R.string.widget_settings_lists_auto_summary)
            lists.size <= NAMED -> lists.joinToString(", ") { it.title }
            else -> resources.getQuantityString(R.plurals.widget_settings_lists_picked, lists.size, lists.size)
        }
    }

    /** The choice of lists is on its way or open: a second tap opens no second one. */
    private var choosing = false

    /** Which lists the widget shows; none ticked, or Automatic: by itself. */
    private fun chooseLists() {
        if (choosing) return
        choosing = true
        val app = requireContext().applicationContext
        lifecycleScope.launch {
            val choices = PlaylistWidgets.choices(app)
            val ticks = PlaylistWidgets.lists(app).first().left(picked)
            // One picked earlier that is not among them now (unpinned since, or the account's are still being read) stays to be unticked.
            val all = (choices + ticks).distinctBy { it.key }
            val ticked = BooleanArray(all.size) { i -> ticks.any { it.key == all[i].key } }
            fun pick(lists: List<PlaylistTile>?) {
                picked = lists?.takeIf { it.isNotEmpty() }
                refresh()
            }
            OneDialog(requireContext())
                .setTitle(R.string.widget_settings_lists)
                .setMultiChoiceItems(all.map { if (it.online) getString(R.string.widget_settings_lists_online, it.title) else it.title }.toTypedArray(), ticked) { _, which, on -> ticked[which] = on }
                .setNeutralButton(R.string.widget_settings_lists_auto) { _, _ -> pick(null) }
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ -> pick(all.filterIndexed { i, _ -> ticked[i] }) }
                .setOnDismissListener { choosing = false }
                .show()
        }
    }

    /** The preview's covers being read: a newer look or choice takes over. */
    private var refreshing: Job? = null

    private fun refresh() {
        val ctx = requireContext().applicationContext
        val preview = page.preview
        val look = look
        refreshing?.cancel()
        refreshing = lifecycleScope.launch {
            if (lists) {
                ctx.graph.userLists.load()
                val there = PlaylistWidgets.lists(ctx).first()
                sayPicked(there.left(picked))
                val tiles = there.on(picked)
                val covers = ConcurrentHashMap<Pair<String, Int>, Bitmap>()
                val scene = PlaylistWidgets.Scene(WidgetStore.nowPlaying(ctx))
                fun show() = preview.show(look, tiles, covers, scene.copy(colour = PlaylistWidgets.colourNow(ctx, look, tiles, scene)))
                PlaylistWidgets.loadColour(ctx, look, tiles, scene)
                PlaylistWidgets.loadCovers(ctx, tiles, listOf(preview.size()), scene, covers, ::show)
                show()
            } else if (listening) {
                val brief = ListeningBrief.now(ctx)
                preview.show(look, brief, ListeningWidgets.cover(ctx, brief, preview.size(), look))
            } else {
                val state = WidgetStore.nowPlaying(ctx)
                preview.show(look, state)
                val size = preview.size()
                if (MusicWidgets.loadCover(ctx, state.artworkUrl, size, full = MusicWidgets.full(look, size, state)) != null) preview.show(look, state)
            }
        }
    }

    companion object {
        /** Up to this many picked lists are named in the row; more are counted. */
        private const val NAMED = 3
        private const val LOOK = "look"
        private const val BASIC = "basic"
        private const val DYNAMIC = "dynamic"
        private const val LISTS = "lists"

        fun themeLabel(theme: WidgetLook.Theme) = when (theme) {
            WidgetLook.Theme.SYSTEM -> R.string.widget_settings_theme_system
            WidgetLook.Theme.LIGHT -> R.string.widget_settings_theme_light
            WidgetLook.Theme.DARK -> R.string.widget_settings_theme_dark
        }

        private fun colourLabel(from: WidgetLook.ColourFrom) = when (from) {
            WidgetLook.ColourFrom.SONG -> R.string.widget_settings_colour_from_song
            WidgetLook.ColourFrom.LIST -> R.string.widget_settings_colour_from_list
        }
    }
}
