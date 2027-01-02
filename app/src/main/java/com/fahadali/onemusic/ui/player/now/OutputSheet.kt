package com.fahadali.onemusic.ui.player.now

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioDeviceInfo
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastDevice
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.sound.BluetoothCodec
import com.fahadali.onemusic.engine.sound.BluetoothCodecs
import com.fahadali.onemusic.engine.sound.SoundRuntime
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.spotify.PlayerSources
import com.fahadali.onemusic.ui.common.BusySpinner
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.R as OuiR
import com.fahadali.onemusic.ui.oneui95.OneSheet
import com.fahadali.onemusic.ui.oneui95.RadioRow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Where the music plays: this phone, what is plugged in and what is connected, and the TVs and speakers on the same Wi-Fi, the one
 * playing marked; its volume; and the ways to more (a new Bluetooth device, the phone's own panel for what it can reach itself). A tap
 * moves OneMusic's sound there at once ([OutputDevices.choose], [CastSession.playOn]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OutputSheet : OneSheet(R.layout.sheet_output) {

    private lateinit var devices: OutputDevices
    private lateinit var rows: LinearLayout
    private lateinit var volume: NowPlayingVolume
    private lateinit var codecs: BluetoothCodecs
    private lateinit var cast: CastSession
    private lateinit var search: View

    /** The TVs and speakers on the same Wi-Fi. */
    private var tvs: List<CastDevice> = emptyList()

    /** What is said while there are none. */
    private var searchSays = R.string.cast_searching

    /** The rows there are, by place: each stays the same view as long as its place is there, so nothing blinks and TalkBack keeps its own. */
    private var shown: Map<String, View> = emptyMap()

    /** Somewhere the music can play, as its row shows it. */
    private class Place(
        val key: String,
        val kind: Output.Kind,
        val name: String,
        /** Under the name; null, nothing. */
        val line: String?,
        val playing: Boolean,
        val busy: Boolean = false,
        val icon: Int = kind.icon,
        val tap: (View) -> Unit,
    )

    /** What the line says without a codec, once the listener has answered. */
    private var answered: Int? = null

    private val askNearby = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) codecs.listen()
        answered = if (granted) R.string.output_codec_later else R.string.output_playing_here
        show()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        devices = OutputDevices(ctx, ctx.graph.runtime)
        codecs = ctx.graph.bluetoothCodecs
        cast = ctx.graph.cast
        rows = view.findViewById(R.id.output_rows)
        shown = emptyMap()
        val connect = Intent().setClassName(ctx, "com.fahadali.onemusic.ui.spotify.SoloistActivity")
        if (connect.resolveActivityInfo(ctx.packageManager, 0) != null) {
            view.findViewById<View>(R.id.output_sources).isVisible = true
            val youtube = view.findViewById<View>(R.id.source_youtube)
            val spotify = view.findViewById<View>(R.id.source_spotify)
            for (source in listOf(youtube, spotify)) {
                source.background = ThemeColors.roundedRipple(ctx, ROW_RADIUS_DP)
                RadioRow.of(source, source.findViewById<RadioButton>(R.id.output_check))
            }
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    combine(PlayerSources.spotify, PlayerSources.receiverStatus) { track, status ->
                        track?.title to status
                    }.distinctUntilChanged().collect { (title, status) ->
                        bind(youtube, Place("youtube", Output.Kind.PHONE, getString(R.string.tab_youtube_music),
                            null, title == null, icon = OuiR.drawable.ic_oui_listen_outline) {
                            PlayerSources.youtube()
                        })
                        bind(spotify, Place("spotify", Output.Kind.PHONE, getString(R.string.soloist_title),
                            title ?: status ?: getString(R.string.output_spotify_connect), title != null,
                            icon = R.drawable.ic_music_import) {
                            if (title == null && PlayerSources.selectSpotify()) {
                                lifecycleScope.launch { ctx.graph.playbackActions.pause() }
                            } else if (title == null) open(connect)
                        })
                        show()
                    }
                }
            }
        }
        val bar = view.findViewById<VolumeBarView>(R.id.output_volume)
        bar.setColors(ThemeColors.textPrimary(ctx))
        volume = NowPlayingVolume(ctx, bar, hidden = View.GONE)
        search = view.findViewById<View>(R.id.output_search).apply {
            background = null
            stateListAnimator = null
            findViewById<View>(R.id.output_name).isVisible = false
            findViewById<View>(R.id.output_icon).isInvisible = true
            findViewById<View>(R.id.output_check).isInvisible = true
            ViewCompat.setAccessibilityLiveRegion(findViewById(R.id.output_line), ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        }

        row(view.findViewById(R.id.output_bluetooth), OuiR.drawable.ic_oui_add, R.string.output_connect) { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        row(view.findViewById(R.id.output_more), OuiR.drawable.ic_oui_open, R.string.output_more) {
            val activity = requireActivity()
            dismiss()
            AudioOutput.phonePanel(activity)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { ctx.graph.runtime.flow(SoundRuntime.OUTPUT).collect { show() } }
                launch { codecs.codec.collect { show() } }
                launch { cast.state.collect { show() } }
                launch {
                    // Together with other phones every phone plays for itself.
                    ctx.graph.party.state.map { it.inParty }.distinctUntilChanged().flatMapLatest { if (it) flowOf(null) else cast.devices() }.collectLatest {
                        tvs = it.orEmpty()
                        searchSays = if (it == null) R.string.cast_not_together else R.string.cast_searching
                        show()
                        if (it == null || it.isNotEmpty()) return@collectLatest
                        delay(SEARCH_MS)
                        searchSays = R.string.cast_none_found
                        show()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        codecs.start()
        devices.watch(::show)
        volume.start()
    }

    override fun onStop() {
        super.onStop()
        codecs.stop()
        devices.stop()
        volume.stop()
    }

    private fun show() {
        val spotify = PlayerSources.spotify.value != null
        val away = if (spotify) CastState.Phone else cast.state.value
        val places = if (spotify) here(away) else here(away) + onTheWifi(away)
        val views = places.associate { it.key to (shown[it.key] ?: newRow()) }
        if (views.keys.toList() != shown.keys.toList()) {
            rows.removeAllViews()
            views.values.forEach(rows::addView)
        }
        shown = views
        for (place in places) bind(views.getValue(place.key), place)

        val looks = searchSays == R.string.cast_searching
        search.isVisible = !spotify && tvs.isEmpty() && away.device == null
        search.findViewById<View>(R.id.output_busy).isVisible = looks
        search.findViewById<TextView>(R.id.output_line).setText(searchSays)
    }

    /** The phone, and what is plugged in or connected to it. */
    private fun here(away: CastState): List<Place> {
        val all = devices.all()
        val now = if (away is CastState.There) null else devices.current(all)
        return all.map { output ->
            val playing = output == now
            // The way it plays can be asked for with a tap, but not while a TV is about to take over: the tap keeps the music here then.
            val here = playing && away == CastState.Phone
            val asks = here && output.bluetooth && !codecs.allowed && answered == null
            val classic = output.device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            val line = when {
                asks -> getString(if (classic) R.string.output_show_codec else R.string.output_identify_device)
                here && classic -> codecs.codec.value?.let(::line) ?: getString(answered ?: R.string.output_playing_here)
                playing -> getString(R.string.output_playing_here)
                output.bluetooth && tvs.any { it.name.equals(output.name, ignoreCase = true) } -> getString(R.string.output_over_bluetooth)
                else -> null
            }
            Place("here-${output.id}-${output.name}", output.kind, output.name, line, playing, icon = output.icon) {
                val home = cast.state.value == CastState.Phone
                cast.playHere()
                if (home && output.id == devices.current()?.id) {
                    // The one playing: a tap asks to see how it plays.
                    if (asks) BluetoothCodecs.PERMISSION?.let(askNearby::launch)
                } else {
                    Haptics.tick(it)
                    devices.choose(output)
                }
            }
        }
    }

    /** The TVs and speakers on the same Wi-Fi. The one playing stays in its place while the network is still being asked who is there. */
    private fun onTheWifi(away: CastState): List<Place> =
        (tvs + listOfNotNull(away.device)).distinctBy(CastDevice::id).sortedBy { it.name.lowercase() }.map { tv ->
            val its = away.device?.id == tv.id
            val line = when {
                its && away is CastState.Connecting -> getString(R.string.cast_connecting)
                its && away is CastState.There -> getString(if (away.waiting) R.string.cast_waiting else R.string.output_playing_here)
                devices.all().any { it.name.equals(tv.name, ignoreCase = true) } -> getString(R.string.output_over_wifi)
                else -> null
            }
            Place("wifi-${tv.id}", tv.kind, tv.name, line, playing = its && away is CastState.There, busy = its && away is CastState.Connecting) {
                val at = cast.state.value
                if (at.device?.id != tv.id) {
                    Haptics.tick(it)
                    cast.playOn(tv)
                } else if (at is CastState.Connecting) {
                    // Changed their mind.
                    Haptics.tick(it)
                    cast.playHere()
                }
            }
        }

    private fun newRow(): View = LayoutInflater.from(rows.context).inflate(R.layout.item_output, rows, false).also { row ->
        row.background = ThemeColors.roundedRipple(row.context, ROW_RADIUS_DP)
        RadioRow.of(row, row.findViewById<RadioButton>(R.id.output_check))
        // What becomes of a tap on a TV is said there, a while later.
        ViewCompat.setAccessibilityLiveRegion(row.findViewById(R.id.output_line), ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
    }

    private fun bind(row: View, place: Place) {
        row.findViewById<ImageView>(R.id.output_icon).setImageResource(place.icon)
        row.findViewById<TextView>(R.id.output_name).apply {
            text = place.name
            contentDescription = spoken(place)
        }
        row.findViewById<TextView>(R.id.output_line).apply {
            isVisible = place.line != null
            if (place.line != null && place.line != text.toString()) text = place.line
        }
        row.findViewById<RadioButton>(R.id.output_check).apply {
            isInvisible = place.busy
            isChecked = place.playing
        }
        row.findViewById<BusySpinner>(R.id.output_busy).isVisible = place.busy
        row.setOnClickListener(place.tap)
    }

    /** The name, with what it is where only the picture says so. */
    private fun spoken(place: Place): String {
        val what = getString(
            when (place.kind) {
                Output.Kind.TV -> R.string.output_tv
                Output.Kind.SPEAKER -> R.string.output_speaker
                else -> return place.name
            },
        )
        return if (place.name.contains(what, ignoreCase = true)) place.name else getString(R.string.output_named, place.name, what)
    }

    /** "LDAC · 96 kHz · 24-bit · 990 kbps". */
    private fun line(codec: BluetoothCodec): String = listOfNotNull(
        codec.name,
        codec.sampleRateHz?.let(StreamStatusText(requireContext())::khz),
        codec.bits?.let { getString(R.string.output_bits, it) },
        codec.ldacKbps?.let { if (it > 0) getString(R.string.stream_kbps, it) else getString(R.string.output_ldac_adaptive) },
    ).joinToString(getString(R.string.stream_separator))

    private fun row(view: View, icon: Int, label: Int, action: () -> Unit) {
        view.findViewById<ImageView>(R.id.output_icon).setImageResource(icon)
        view.findViewById<TextView>(R.id.output_name).setText(label)
        view.findViewById<View>(R.id.output_line).isVisible = false
        view.findViewById<View>(R.id.output_check).isInvisible = true
        view.background = ThemeColors.roundedRipple(view.context, ROW_RADIUS_DP)
        view.setOnClickListener { action() }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return
        }
    }

    companion object {
        const val TAG = "output"
        private const val ROW_RADIUS_DP = 18f

        /** TVs answer within a moment; after this it is said that there are none, while the looking goes on. */
        private const val SEARCH_MS = 5_000L

        fun show(activity: FragmentActivity) {
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            OutputSheet().show(manager, TAG)
        }
    }
}
