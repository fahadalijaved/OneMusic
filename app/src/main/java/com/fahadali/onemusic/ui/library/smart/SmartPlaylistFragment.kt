package com.fahadali.onemusic.ui.library.smart

import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.SmartRules
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.PlaylistDialogs
import com.fahadali.onemusic.ui.oneui95.AnswerPill
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.settings.SettingsPageFragment
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import java.util.Calendar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The page of a playlist that fills itself (res/xml/prefs_smart_playlist.xml). With a playlist's id ([EXTRA_ID]) its rules change as they
 * are set; without one it is made with Create over the foot ([AnswerPill]). The name's row says how many songs it has, or would have.
 */
class SmartPlaylistFragment : SettingsPageFragment() {

    private val id: String? get() = arguments?.getString(EXTRA_ID)
    private var rules = SmartRules(addedDays = 30)
    private var name = ""
    private var counting: Job? = null
    private var answers: AnswerPill? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_smart_playlist)
        val graph = requireContext().graph
        val titles = graph.playlists.playlists.value.orEmpty()
        val mine = titles.firstOrNull { it.id == id }
        rules = savedInstanceState?.getString(STATE_RULES)?.let(SmartRules::parse) ?: mine?.rules ?: rules
        name = savedInstanceState?.getString(STATE_NAME) ?: mine?.title ?: PlaylistStore.nextDefaultName(titles.map { it.title }, getString(R.string.smart_default_name))
        tap("smart_name") {
            PlaylistDialogs.rename(requireContext(), name, graph.playlists.playlists.value.orEmpty().map { it.title }) { title ->
                name = title
                id?.let { list -> lifecycleScope.launch { graph.userLists.renamePlaylist(list, title) } }
                show()
            }
        }
        tap("smart_added") { choose(R.string.smart_added, listOf(null, 7, 30, 90, 365), rules.addedDays, ::added) { change(rules.copy(addedDays = it)) } }
        tap("smart_plays") { choose(R.string.smart_plays, listOf(null, 0, 1, 5, 10, 25, 50), rules.plays, ::plays) { change(rules.copy(plays = it)) } }
        tap("smart_rested") { choose(R.string.smart_rested, listOf(null, 7, 30, 90, 180, 365), rules.restedDays, ::rested) { change(rules.copy(restedDays = it)) } }
        tap("smart_released") {
            choose(R.string.smart_released, listOf(null) + decades(), rules.yearFrom?.let { it to (rules.yearTo ?: it) } ?: rules.yearTo?.let { 0 to it }, ::released) {
                change(rules.copy(yearFrom = it?.first?.takeIf { from -> from > 0 }, yearTo = it?.second))
            }
        }
        tap("smart_artist") {
            PlaylistDialogs.words(requireContext(), R.string.smart_artist, R.string.smart_artist_hint, rules.artist.orEmpty()) { change(rules.copy(artist = it.ifBlank { null })) }
        }
        tap("smart_genre") {
            lifecycleScope.launch {
                val genres = (graph.librarySource.current() as? LibraryState.Ready)?.genres.orEmpty().map { it.title }
                choose(R.string.smart_genre, listOf(null) + genres, rules.genre, { it ?: getString(R.string.smart_genre_any) }) { change(rules.copy(genre = it)) }
            }
        }
        switch("smart_favourites", rules.favourites) { change(rules.copy(favourites = it)) }
        switch("smart_on_phone", rules.onPhone) { change(rules.copy(onPhone = it)) }
        tap("smart_order") { choose(R.string.smart_order, SmartRules.Order.entries.toList(), rules.order, ::order) { change(rules.copy(order = it)) } }
        tap("smart_limit") { choose(R.string.smart_limit, listOf(25, 50, 100, 250, 500), rules.limit, Int::toString) { change(rules.copy(limit = it)) } }
        preferenceScreen.addBottomInset()
    }

    private fun create() {
        answers?.canSayYes = false
        val graph = requireContext().graph
        lifecycleScope.launch {
            val made = graph.playlists.createSmart(name, rules)
            graph.smartPlaylists.start(graph.appScope)
            val page = activity ?: return@launch
            if (made != null) DetailFragment.open(page, made)
            page.finish()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // One that is there needs no making.
        if (id == null) answers = AnswerPill(
            requireActivity().findViewById(R.id.settings_frame), view.findViewById(android.R.id.list_container), listView,
            R.string.queue_cancel, R.string.smart_create, { activity?.finish() }, ::create,
        )
        show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        answers?.place()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        answers = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_RULES, rules.write())
        outState.putString(STATE_NAME, name)
    }

    private fun change(next: SmartRules) {
        if (next == rules) return
        rules = next
        id?.let { list -> lifecycleScope.launch { requireContext().graph.playlists.setRules(list, next) } }
        show()
    }

    /** What every row says of the rules as they are. */
    private fun show() {
        summary("smart_name", name)
        summary("smart_added", added(rules.addedDays))
        summary("smart_plays", plays(rules.plays))
        summary("smart_rested", rested(rules.restedDays))
        summary("smart_released", released(rules.yearFrom?.let { it to (rules.yearTo ?: it) } ?: rules.yearTo?.let { 0 to it }))
        summary("smart_artist", rules.artist ?: getString(R.string.smart_artist_any))
        summary("smart_genre", rules.genre ?: getString(R.string.smart_genre_any))
        summary("smart_order", order(rules.order))
        summary("smart_limit", rules.limit.toString())
        counting?.cancel()
        counting = viewLifecycleOwner.lifecycleScope.launch {
            delay(COUNT_AFTER_MS)
            val count = requireContext().graph.smartPlaylists.count(rules) ?: return@launch
            summary("smart_name", "$name · ${resources.getQuantityString(R.plurals.smart_now, count, count)}")
        }
    }

    private fun added(days: Int?) = if (days == null) getString(R.string.smart_added_any) else resources.getQuantityString(R.plurals.smart_last_days, days, days)

    private fun plays(times: Int?) = when (times) {
        null -> getString(R.string.smart_plays_any)
        0 -> getString(R.string.smart_plays_never)
        else -> resources.getQuantityString(R.plurals.smart_times, times, times)
    }

    private fun rested(days: Int?) = if (days == null) getString(R.string.smart_rested_any) else resources.getQuantityString(R.plurals.smart_not_days, days, days)

    private fun released(years: Pair<Int, Int>?) = when {
        years == null -> getString(R.string.smart_released_any)
        years.first <= 0 -> getString(R.string.smart_released_before, years.second + 1)
        else -> getString(R.string.smart_released_decade, years.first, years.second)
    }

    /** This decade back to the eighties, and all that is older (from year 0). */
    private fun decades(): List<Pair<Int, Int>> {
        val newest = Calendar.getInstance().get(Calendar.YEAR) / 10 * 10
        return (newest downTo OLDEST_DECADE step 10).map { it to it + 9 } + (0 to OLDEST_DECADE - 1)
    }

    private fun order(order: SmartRules.Order) = getString(
        when (order) {
            SmartRules.Order.ADDED -> R.string.smart_order_added
            SmartRules.Order.MOST_PLAYED -> R.string.smart_order_plays
            SmartRules.Order.LONGEST_RESTED -> R.string.smart_order_rested
            SmartRules.Order.TITLE -> R.string.smart_order_title
            SmartRules.Order.SHUFFLED -> R.string.smart_order_shuffled
        },
    )

    private fun <T> choose(title: Int, choices: List<T>, now: T, words: (T) -> String, chosen: (T) -> Unit) {
        val ctx = context ?: return
        OneDialog(ctx)
            .setTitle(title)
            .setSingleChoiceItems(choices.map(words).toTypedArray(), choices.indexOf(now)) { dialog, which ->
                chosen(choices[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun tap(key: String, act: () -> Unit): Preference = requireNotNull(findPreference<Preference>(key)).apply {
        setSummaryUpdatable(true)
        setOnPreferenceClickListener { act(); true }
    }

    private fun switch(key: String, on: Boolean, set: (Boolean) -> Unit) = requireNotNull(findPreference<TwoStatePreference>(key)).apply {
        isChecked = on
        setOnPreferenceChangeListener { _, v -> set(v as Boolean); true }
    }

    private fun summary(key: String, text: String) {
        findPreference<Preference>(key)?.summary = text
    }

    companion object {
        /** The playlist to change; none makes a new one. */
        const val EXTRA_ID = "com.fahadali.onemusic.extra.SMART_PLAYLIST"
        private const val STATE_RULES = "smart:rules"
        private const val STATE_NAME = "smart:name"
        private const val COUNT_AFTER_MS = 250L
        private const val OLDEST_DECADE = 1980
    }
}
