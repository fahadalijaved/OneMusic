package com.fahadali.onemusic.ui.library

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.share.RingtoneMaker
import com.fahadali.onemusic.share.RingtoneMaker.Use
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.AnswerPill
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.oneui95.RadioRow
import com.fahadali.onemusic.ui.oneui95.WorkingDialog
import com.fahadali.onemusic.ui.player.now.PlayerTime
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Set as: a song on the phone as the ringtone, the notification sound or the alarm, laid out as One UI 9.5's music app has it. Which part of
 * the song first, from its start or from a place of your own (a slider under that row); then what for. A part plays as soon as it is chosen.
 * Cancel and Save float over the foot. The first time, Android asks for the right to change the phone's sounds on a page of its own.
 */
class SetAsActivity : SubPageActivity() {

    private enum class Part { START, OWN }

    private lateinit var answers: AnswerPill
    private lateinit var working: WorkingDialog
    private lateinit var parts: Map<Part, View>
    private lateinit var uses: Map<Use, View>
    private lateinit var slider: SeslSeekBar
    private lateinit var startTime: TextView
    private var part = Part.START
    private var use = Use.CALLS
    private var ownStartMs = 0L
    private var preview: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var previewEnd: Job? = null
    private var making = false

    private val uri: Uri get() = intent.getStringExtra(EXTRA_URI)!!.toUri()
    private val durationMs: Long get() = intent.getLongExtra(EXTRA_DURATION, 0L)
    private val startMs: Long get() = if (part == Part.OWN) ownStartMs else 0L

    override val canReopen: Boolean get() = !making

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_set_as)
        findViewById<ToolbarLayout>(R.id.set_as_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (opensWindow) showNavigationButtonAsBack = false
        }
        // What was chosen before the page was made again, or before it opened in its other form (folded or unfolded).
        (savedInstanceState ?: intent.getBundleExtra(EXTRA_CHOSEN))?.let {
            part = Part.entries[it.getInt(KEY_PART)]
            use = Use.entries[it.getInt(KEY_USE)]
            ownStartMs = it.getLong(KEY_START)
        }
        parts = mapOf(Part.START to row(R.id.set_as_start, R.string.set_as_from_start), Part.OWN to row(R.id.set_as_own, R.string.set_as_own_part))
        uses = mapOf(
            Use.CALLS to row(R.id.set_as_calls, R.string.ringtone_calls),
            Use.NOTIFICATIONS to row(R.id.set_as_notifications, R.string.ringtone_notifications),
            Use.ALARMS to row(R.id.set_as_alarms, R.string.ringtone_alarms),
        )
        for ((of, row) in parts) row.setOnClickListener { choosePart(of) }
        for ((of, row) in uses) row.setOnClickListener {
            use = of
            show()
        }
        // Before Android 10 the whole song is set: there is no part to choose.
        findViewById<View>(R.id.set_as_parts).isVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && durationMs > 0
        setUpSlider()
        answers = AnswerPill(findViewById(R.id.set_as_frame), findViewById(R.id.set_as_stage), findViewById(R.id.set_as_scroll), R.string.queue_cancel, R.string.edit_song_save, ::finish, ::save)
        working = WorkingDialog(this, lifecycleScope, R.string.ringtone_setting)
        show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        answers.place()
    }

    private fun row(id: Int, @StringRes name: Int): View = findViewById<View>(id).apply {
        findViewById<TextView>(R.id.set_as_name).setText(name)
        RadioRow.of(this, findViewById(R.id.radio))
    }

    private fun setUpSlider() {
        startTime = findViewById(R.id.set_as_start_time)
        findViewById<TextView>(R.id.set_as_end_time).text = PlayerTime.format(durationMs)
        slider = findViewById(R.id.set_as_slider)
        slider.max = (RingtoneMaker.lastStart(durationMs) / STEP_MS).toInt().coerceAtLeast(1)
        slider.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                ownStartMs = progress * STEP_MS
                part = Part.OWN
                show()
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) = stopPreview()
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) = startPreview()
        })
    }

    /** The part plays as soon as it is chosen; another tap on it while it plays stops it. */
    private fun choosePart(of: Part) {
        val again = part == of && preview != null
        part = of
        show()
        stopPreview()
        if (!again) startPreview()
    }

    private fun show() {
        for ((of, row) in parts) row.findViewById<RadioButton>(R.id.radio).isChecked = of == part
        for ((of, row) in uses) row.findViewById<RadioButton>(R.id.radio).isChecked = of == use
        val step = (ownStartMs / STEP_MS).toInt()
        if (slider.progress != step) slider.progress = step
        startTime.text = PlayerTime.format(ownStartMs)
        val end = minOf(ownStartMs + use.lengthMs, durationMs)
        ViewCompat.setStateDescription(slider, getString(R.string.ringtone_part, PlayerTime.format(ownStartMs), PlayerTime.format(end)))
    }

    /** Plays the part; the music pauses for it and goes on afterwards (audio focus). */
    private fun startPreview() {
        val audio = getSystemService(AudioManager::class.java)
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { if (it < 0) stopPreview() }
            .build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focus = request
        val player = MediaPlayer()
        preview = player
        try {
            player.setAudioAttributes(attributes)
            player.setDataSource(this, uri)
            player.setOnPreparedListener {
                it.setOnSeekCompleteListener { ready -> ready.start() }
                it.seekTo(startMs, MediaPlayer.SEEK_CLOSEST)
            }
            player.setOnCompletionListener { stopPreview() }
            player.setOnErrorListener { _, _, _ -> stopPreview(); true }
            player.prepareAsync()
        } catch (_: Exception) {
            stopPreview()
            return
        }
        previewEnd = lifecycleScope.launch {
            delay(use.lengthMs)
            stopPreview()
        }
    }

    private fun stopPreview() {
        previewEnd?.cancel()
        previewEnd = null
        preview?.release()
        preview = null
        focus?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun save() {
        if (making) return
        stopPreview()
        if (!Settings.System.canWrite(this)) {
            askToChangeSounds()
            return
        }
        busy(true)
        val address = intent.getStringExtra(EXTRA_URI)!!
        val song = Song(videoId = address, title = intent.getStringExtra(EXTRA_TITLE).orEmpty(), artist = "", thumbnailUrl = null, localUri = address)
        val app = applicationContext
        val of = use
        val at = startMs
        // In the app's scope: the sound is set even if the page goes meanwhile.
        app.graph.appScope.launch(Dispatchers.Main) {
            val done = RingtoneMaker(app).set(song, at, of)
            if (isDestroyed) return@launch
            busy(false)
            if (!done) {
                findViewById<View>(R.id.set_as_stage).snack(R.string.ringtone_failed)
                return@launch
            }
            val said = when (of) {
                Use.CALLS -> R.string.ringtone_done_calls
                Use.NOTIFICATIONS -> R.string.ringtone_done_notifications
                Use.ALARMS -> R.string.ringtone_done_alarms
            }
            // The page goes at once: what it has to say stands over whatever is under it.
            Toast.makeText(app, said, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun busy(on: Boolean) {
        making = on
        answers.canSayYes = !on
        working.show(on)
        if (!on) reopenInOtherForm()
    }

    /** Changing the phone's sounds is a right Android gives on its own page; Save is tapped again after it. */
    private fun askToChangeSounds() {
        OneDialog(this)
            .setTitle(R.string.ringtone_access_title)
            .setMessage(R.string.ringtone_access)
            .setPositiveButton(R.string.action_open_settings) { _, _ ->
                val page = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, "package:$packageName".toUri())
                runCatching { startActivity(page) }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onStop() {
        stopPreview()
        super.onStop()
    }

    private fun chosen(into: Bundle): Bundle = into.apply {
        putInt(KEY_PART, part.ordinal)
        putInt(KEY_USE, use.ordinal)
        putLong(KEY_START, ownStartMs)
    }

    override fun onReopen() {
        intent.putExtra(EXTRA_CHOSEN, chosen(Bundle()))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        chosen(outState)
    }

    companion object {
        private const val EXTRA_URI = "com.fahadali.onemusic.extra.SET_AS_URI"
        private const val EXTRA_TITLE = "com.fahadali.onemusic.extra.SET_AS_TITLE"
        private const val EXTRA_DURATION = "com.fahadali.onemusic.extra.SET_AS_DURATION"
        private const val EXTRA_CHOSEN = "com.fahadali.onemusic.extra.SET_AS_CHOSEN"
        private const val KEY_PART = "part"
        private const val KEY_USE = "use"
        private const val KEY_START = "start"

        /** The slider's step. */
        private const val STEP_MS = 500L

        /** Whether [song] can be set: a file on the phone. */
        fun takes(song: Song): Boolean = song.localUri != null

        fun intent(context: Context, song: Song): Intent = Intent(context, SetAsActivity::class.java)
            .putExtra(EXTRA_URI, song.localUri)
            .putExtra(EXTRA_TITLE, song.title)
            .putExtra(EXTRA_DURATION, song.durationMillis())

        fun open(activity: Activity, song: Song) = SubPages.open(activity, intent(activity, song), SubPages.Place.MIDDLE)
    }
}
