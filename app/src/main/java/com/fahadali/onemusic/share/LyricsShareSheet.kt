package com.fahadali.onemusic.share

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.LyricsCardStyles
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.permissions.MusicFolder
import com.fahadali.onemusic.ui.player.lyrics.LyricsViewModel
import com.fahadali.onemusic.ui.oneui95.OneSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Share lyrics: the picked lines as a card, previewed exactly as it will be sent (the same pixels: rendered once on a worker, never on
 * the main thread), in the look picked (Cover, Story or Clear; remembered) with or without OneMusic's name (remembered).
 *
 * - **Share picture** writes the card to cacheDir/share/lyrics.png (over the last one) and offers it to other apps through the chooser.
 * - **Save to Pictures** puts it in Pictures/OneMusic and says so.
 * - **Share video** (timed lyrics only) makes an MP4 of the lines being sung ([LyricsShareVideo]) with the song's sound when the song
 *   is on the phone, silent otherwise (the sheet says so); a progress bar with Cancel while it is made, and closing the sheet stops it.
 *
 * The lines come from [LyricsViewModel.shareRequest] (kept there across a rotation); with none the sheet closes.
 */
open class LyricsShareSheet : OneSheet(R.layout.sheet_lyrics_share) {

    private val viewModel: LyricsViewModel by activityViewModels { LyricsViewModel.Factory }

    private lateinit var request: LyricsShareRequest
    private lateinit var preview: ImageView
    private lateinit var busy: View
    private lateinit var logo: SwitchCompat
    private lateinit var styles: LinearLayout
    protected lateinit var note: TextView
    protected lateinit var sharePicture: Button
    protected lateinit var save: Button
    private lateinit var video: Button
    private lateinit var progressRow: View
    private lateinit var progressBar: androidx.appcompat.widget.SeslProgressBar
    private lateinit var progressText: TextView
    private var videoJob: Job? = null

    private var cover: Bitmap? = null
    private var coverLoaded = false

    /** The card on screen, and the look it was drawn in. */
    protected var card: Bitmap? = null
        private set
    private var renderJob: Job? = null

    /** Renders run (tests). */
    var renders = 0
        private set

    protected val style: String get() = requireContext().graph.settings[Keys.LYRICS_CARD_STYLE]
    protected val showLogo: Boolean get() = requireContext().graph.settings[Keys.LYRICS_CARD_LOGO]

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val pending = viewModel.shareRequest
        if (pending == null) {
            dismissAllowingStateLoss()
            return
        }
        request = pending
        preview = view.findViewById(R.id.share_preview)
        // The preview's corners rounded like the page's cards (the card itself is sent square).
        preview.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, outline: android.graphics.Outline) =
                outline.setRoundRect(0, 0, v.width, v.height, ThemeColors.dp(v.context, PREVIEW_RADIUS_DP))
        }
        preview.clipToOutline = true
        busy = view.findViewById(R.id.share_preview_busy)
        logo = view.findViewById(R.id.share_logo)
        styles = view.findViewById(R.id.share_styles)
        note = view.findViewById(R.id.share_note)
        sharePicture = view.findViewById(R.id.share_picture)
        save = view.findViewById(R.id.share_save)
        video = view.findViewById(R.id.share_video)
        progressRow = view.findViewById(R.id.share_progress_row)
        progressBar = view.findViewById(R.id.share_progress)
        progressText = view.findViewById(R.id.share_progress_text)
        video.visibility = if (request.timed) View.VISIBLE else View.GONE
        video.setOnClickListener { shareVideo() }
        view.findViewById<View>(R.id.share_progress_cancel).setOnClickListener { cancelVideo() }

        buildStyleChips()
        logo.isChecked = showLogo
        view.findViewById<View>(R.id.share_logo_row).setOnClickListener {
            val on = !logo.isChecked
            logo.isChecked = on
            requireContext().graph.settings[Keys.LYRICS_CARD_LOGO] = on
            render()
        }
        sharePicture.setOnClickListener { sharePicture() }
        save.setOnClickListener { MusicFolder.ask(requireActivity()) { if (view != null) saveToPictures() } }
        render()
    }

    /** The lines being shared. */
    protected fun request(): LyricsShareRequest = request

    // ---------------------------------------------------------------- the look

    private fun buildStyleChips() {
        val ctx = requireContext()
        val res = ctx.resources
        LyricsCardStyles.ALL.forEachIndexed { i, word ->
            val name = when (word) {
                LyricsCardStyles.STORY -> R.string.lyrics_share_style_story
                LyricsCardStyles.CLEAR -> R.string.lyrics_share_style_clear
                else -> R.string.lyrics_share_style_cover
            }
            val chip = Chips.make(ctx, getString(name)) {
                if (style == word) return@make
                ctx.graph.settings[Keys.LYRICS_CARD_STYLE] = word
                renderChips()
                render()
            }
            chip.tag = word
            styles.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.touch_min)).apply {
                if (i > 0) marginStart = res.getDimensionPixelSize(R.dimen.online_chip_gap)
            })
        }
        renderChips()
    }

    /** The chosen look's chip filled with the accent. */
    private fun renderChips() {
        for (i in 0 until styles.childCount) (styles.getChildAt(i) as TextView).let { Chips.mark(it, it.tag == style) }
    }

    // ---------------------------------------------------------------- the card

    /** Draws the card in the chosen look, on a worker; the preview shows it once it is in. */
    protected fun render() {
        renderJob?.cancel()
        busy.visibility = View.VISIBLE
        sharePicture.isEnabled = false
        save.isEnabled = false
        video.isEnabled = false
        val look = style
        val mark = showLogo
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            val ctx = requireContext().applicationContext
            if (!coverLoaded) {
                cover = runCatching { CardPaint.loadCover(ctx, request.artworkUrl) }.getOrNull()
                coverLoaded = true
            }
            val bitmap = withContext(Dispatchers.Default) {
                runCatching { LyricsShareCard.painter(request, look, mark, cover).render(null) }.getOrNull()
            }
            renders++
            busy.visibility = View.GONE
            if (bitmap == null) {
                view?.snack(R.string.lyrics_share_failed)
                return@launch
            }
            card = bitmap
            preview.setImageBitmap(bitmap)
            preview.background = if (look == LyricsCardStyles.CLEAR) checkerboard() else null
            sharePicture.isEnabled = videoJob == null
            save.isEnabled = videoJob == null
            video.isEnabled = videoJob == null
            onCardReady()
        }
    }

    /** A clear card shows on a faint checkerboard, so its transparency reads as such. */
    private fun checkerboard() = CheckerDrawable(ThemeColors.inset(requireContext()))

    /** Called once a card is on screen. */
    protected open fun onCardReady() {}

    private fun sharePicture() {
        val bitmap = card ?: return
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { ShareFiles.writePicture(ctx, bitmap) }.getOrNull() }
            if (file == null) {
                view?.snack(R.string.lyrics_share_failed)
                return@launch
            }
            send(ShareFiles.chooser(ctx, file, ShareFiles.PICTURE_MIME, getString(R.string.lyrics_share_chooser)))
        }
    }

    /** Starts [chooser] (tests see it here). */
    protected open fun send(chooser: android.content.Intent) {
        try {
            startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            view?.snack(R.string.lyrics_share_failed)
        }
    }

    // ---------------------------------------------------------------- the video

    private fun shareVideo() {
        if (videoJob != null || !request.timed) return
        val ctx = requireContext().applicationContext
        val graph = ctx.graph
        val look = style
        val mark = showLogo
        setMaking(true)
        showProgress(0)
        videoJob = viewLifecycleOwner.lifecycleScope.launch {
            val audio = withContext(Dispatchers.IO) {
                ShareAudioSource(
                    downloaded = { id -> graph.downloads.fileFor(id)?.uri },
                    songCache = { id -> graph.audioCache.completeCopyOf(id) },
                    scratch = java.io.File(ShareFiles.dir(ctx), ShareFiles.AUDIO),
                ).choose(request.song)
            }
            note.visibility = if (audio == ShareAudioSource.Choice.Silent) View.VISIBLE else View.GONE
            note.setText(R.string.lyrics_share_no_sound)
            val file = runCatching { LyricsShareVideo.export(ctx, request, look, mark, cover, audio) { showProgress(it) } }.getOrNull()
            videoJob = null
            setMaking(false)
            if (file == null) {
                view?.snack(R.string.lyrics_share_video_failed)
                return@launch
            }
            send(ShareFiles.chooser(ctx, file, ShareFiles.VIDEO_MIME, getString(R.string.lyrics_share_chooser)))
        }
    }

    private fun cancelVideo() {
        val job = videoJob ?: return
        videoJob = null
        job.cancel()
        setMaking(false)
    }

    /** While the video is made the actions wait and the progress row shows. */
    private fun setMaking(making: Boolean) {
        progressRow.visibility = if (making) View.VISIBLE else View.GONE
        val ready = !making && card != null
        sharePicture.isEnabled = ready
        save.isEnabled = ready
        video.isEnabled = ready
    }

    private fun showProgress(percent: Int) {
        progressBar.progress = percent
        progressText.text = getString(R.string.lyrics_share_making_video, percent)
    }

    private fun saveToPictures() {
        val bitmap = card ?: return
        val ctx = requireContext().applicationContext
        val name = ShareFiles.nameFor(request.song.title)
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { ShareFiles.saveToPictures(ctx, bitmap, name) }
            view?.snack(if (saved) R.string.lyrics_share_saved else R.string.lyrics_share_save_failed)
        }
    }

    companion object {
        const val TAG = "lyrics_share"
        private const val PREVIEW_RADIUS_DP = 16f
    }
}
