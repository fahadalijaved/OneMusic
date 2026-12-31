package com.fahadali.onemusic.ui.library.edit

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import com.fahadali.onemusic.share.ShareFiles
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.AnswerPill
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.oneui95.WorkingDialog
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.tags.SongFileEditor
import com.fahadali.onemusic.tags.SongFileEditor.CoverEdit
import com.fahadali.onemusic.tags.TagField
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.SubPages
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.flow.combine
import java.io.File
import kotlinx.coroutines.launch

/**
 * Edit song info: the cover (tap to choose another picture, take one, or take it away: [PictureSheet]) and the song's tags, a field each
 * ([EditFieldView]), with Cancel and Save over the foot ([AnswerPill]). Saving changes the file itself, so Android asks for this one file first. Leaving with changes asks whether to keep them.
 */
class EditSongActivity : SubPageActivity(), PictureSheet.Listener {

    private val uri: Uri get() = intent.getStringExtra(EXTRA_URI)!!.toUri()
    private val path: String? get() = intent.getStringExtra(EXTRA_PATH)
    private val viewModel: EditSongViewModel by viewModels { EditSongViewModel.factory(uri, path) }

    private lateinit var fields: Map<TagField, EditText>
    private lateinit var answers: AnswerPill
    private lateinit var saving: WorkingDialog
    private lateinit var art: ImageView
    private lateinit var artBox: View

    /** The fields have been filled from the file (once; after that they are the listener's). */
    private var filled = false

    /** The photo picker or one of Android's dialogs is up: its answer comes back to this page, which stays until then. */
    private var waiting = false

    /** Android has allowed a save whose page isn't ready yet (the app was closed behind the dialog): it is done as soon as it is. */
    private var allowed = false

    private val pickPicture = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { picture ->
        if (picture == null) answered() else viewModel.choosePicture(picture, ::answered)
    }

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) viewModel.choosePicture(cameraFile(), ::answered) else answered()
    }

    /** Android's "Allow OneMusic to modify this audio file?": saved on Allow, nothing on Deny. */
    private val askFirst = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        when {
            it.resultCode == Activity.RESULT_OK -> saveAgain()
            finishing -> unfinished(R.string.edit_song_unfinished_now)
        }
        answered()
    }

    private val askStorage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveAgain() else say(R.string.edit_song_needs_storage)
        answered()
    }

    override val canReopen: Boolean get() = !waiting && !viewModel.saving.value

    private fun answered() {
        waiting = false
        reopenInOtherForm()
    }

    private val leaving = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = leave()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_song)
        findViewById<ToolbarLayout>(R.id.edit_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        fields = FIELDS.mapValues { (field, row) -> field(field, row) }

        art = findViewById(R.id.edit_art)
        artBox = findViewById(R.id.edit_art_box)
        Artwork.styleBox(artBox, resources.getDimension(R.dimen.edit_art_radius), resources.getDimensionPixelSize(R.dimen.art_outline))
        artBox.setOnClickListener { changePicture() }
        Press.card(artBox)

        answers = AnswerPill(findViewById(R.id.edit_frame), findViewById(R.id.edit_stage), findViewById(R.id.edit_scroll), R.string.queue_cancel, R.string.edit_song_save, ::finish, ::save)
        saving = WorkingDialog(this, lifecycleScope, R.string.edit_song_saving)
        onBackPressedDispatcher.addCallback(this, leaving)

        // Edits brought over from the page's other form (folded or unfolded while editing).
        carried?.takeIf { it.uri == uri && savedInstanceState == null }?.let { edits ->
            for ((field, text) in edits.fields) fields.getValue(field).setText(text)
            viewModel.setCover(edits.cover)
            filled = true
        }
        carried = null
        if (savedInstanceState != null) {
            filled = savedInstanceState.getBoolean(KEY_FILLED)
            waiting = savedInstanceState.getBoolean(KEY_WAITING)
            if (viewModel.cover.value == CoverEdit.Keep) {
                when (savedInstanceState.getInt(KEY_COVER)) {
                    COVER_REMOVED -> viewModel.setCover(CoverEdit.Remove)
                    COVER_CHOSEN -> viewModel.restoreCover()
                }
            }
        }
        follow()
    }

    private fun field(field: TagField, row: Row): EditText = findViewById<EditFieldView>(row.row).let { view ->
        // An untitled song goes by its file's name in the lists.
        val fileName = if (field == TagField.TITLE) path?.substringAfterLast('/')?.substringBeforeLast('.') else null
        view.bind(row.label, row.field, row.input, if (field == TagField.TRACK) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT, fileName)
        view.onOpened = {
            view.field.requestFocus()
            WindowCompat.getInsetsController(window, view.field).show(WindowInsetsCompat.Type.ime())
        }
        view.field
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        answers.place()
    }

    private fun follow() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(viewModel.page, viewModel.cover) { page, cover -> page to cover }.collect { (page, cover) -> show(page, cover) }
                }
                launch {
                    viewModel.saving.collect {
                        saving.show(it)
                        // Once the file is being written there is no going back.
                        answers.canSayNo = !it
                        answers.canSayYes = !it && viewModel.page.value is EditSongViewModel.Page.Ready
                        if (!it) reopenInOtherForm()
                    }
                }
                launch { viewModel.results.collect(::saved) }
                launch { viewModel.pictureFailures.collect { say(R.string.edit_song_picture_failed) } }
            }
        }
    }

    private fun show(page: EditSongViewModel.Page, cover: CoverEdit) {
        findViewById<View>(R.id.edit_content).visibility = if (page is EditSongViewModel.Page.Ready) View.VISIBLE else View.INVISIBLE
        answers.canSayYes = page is EditSongViewModel.Page.Ready && !viewModel.saving.value
        when (page) {
            EditSongViewModel.Page.Loading -> Unit
            EditSongViewModel.Page.Unreadable -> {
                leaveSaying(R.string.edit_song_unreadable)
            }
            EditSongViewModel.Page.Unfinished -> unfinished(R.string.edit_song_unfinished_before)
            is EditSongViewModel.Page.Ready -> {
                if (!filled) for ((field, edit) in fields) edit.setText(page.loaded.fields[field])
                filled = true
                showCover(coverNow(page, cover))
                if (allowed) {
                    allowed = false
                    save()
                }
            }
        }
    }

    private fun coverNow(page: EditSongViewModel.Page.Ready, cover: CoverEdit): ByteArray? = when (cover) {
        CoverEdit.Keep -> page.loaded.cover
        CoverEdit.Remove -> null
        is CoverEdit.Replace -> cover.jpeg
    }

    private var shown: ByteArray? = null

    private fun showCover(bytes: ByteArray?) {
        artBox.contentDescription = getString(if (bytes == null) R.string.edit_song_add_picture else R.string.edit_song_change_picture)
        if (bytes === shown) return
        shown = bytes
        art.setImageBitmap(bytes?.let { decode(it, resources.getDimensionPixelSize(R.dimen.edit_art)) })
    }

    private fun changePicture() {
        val page = viewModel.page.value as? EditSongViewModel.Page.Ready ?: return
        if (viewModel.saving.value) return
        PictureSheet.show(supportFragmentManager, removable = coverNow(page, viewModel.cover.value) != null)
    }

    override fun onGallery() {
        waiting = true
        pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    override fun onCamera() {
        waiting = true
        try {
            takePicture.launch(cameraFile())
        } catch (_: ActivityNotFoundException) {
            waiting = false
            say(R.string.edit_song_picture_failed)
        }
    }

    /** Where the camera puts the picture it takes: one file, overwritten by the next one. */
    private fun cameraFile(): Uri = ShareFiles.uriFor(this, File(ShareFiles.dir(this).apply { mkdirs() }, CAMERA_FILE))

    override fun onRemovePicture() {
        val page = viewModel.page.value as? EditSongViewModel.Page.Ready ?: return
        viewModel.setCover(if (page.loaded.cover == null) CoverEdit.Keep else CoverEdit.Remove)
    }

    private fun texts(): Map<TagField, String> = fields.mapValues { it.value.text.toString() }

    private fun save() {
        if (viewModel.page.value !is EditSongViewModel.Page.Ready) return
        if (viewModel.hasChanges(texts())) viewModel.save(texts()) else finish()
    }

    /** What Android was asked for has been allowed: the save it was for goes on. */
    private fun saveAgain() {
        when {
            finishing -> viewModel.finishSaving()
            viewModel.page.value is EditSongViewModel.Page.Ready -> save()
            else -> allowed = true
        }
    }

    /** The save under way is one that was cut short. */
    private var finishing = false

    /** A save of this song was cut short. A whole copy is kept, so all it takes is trying again. */
    private fun unfinished(message: Int) {
        if (asking?.isShowing == true || viewModel.saving.value) return
        asking = OneDialog(this)
            .setTitle(R.string.edit_song_unfinished_title)
            .setMessage(message)
            .setNegativeButton(R.string.edit_song_later) { _, _ -> finish() }
            .setPositiveButton(R.string.edit_song_finish) { _, _ ->
                finishing = true
                viewModel.finishSaving()
            }
            .setCancelable(false)
            .show()
    }

    private var asking: AlertDialog? = null

    private fun saved(result: SongFileEditor.Result) {
        when (result) {
            SongFileEditor.Result.Saved -> {
                leaveSaying(R.string.edit_song_saved)
            }
            is SongFileEditor.Result.AskFirst -> {
                waiting = true
                askFirst.launch(IntentSenderRequest.Builder(result.dialog).build())
            }
            SongFileEditor.Result.NeedsStorage -> {
                waiting = true
                askStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            SongFileEditor.Result.NoRoom -> say(R.string.edit_song_no_room)
            SongFileEditor.Result.Failed -> if (finishing) unfinished(R.string.edit_song_unfinished_now) else say(R.string.edit_song_failed)
            SongFileEditor.Result.Unfinished -> unfinished(R.string.edit_song_unfinished_now)
        }
    }

    private fun leave() {
        when {
            // The file is being written: a moment, and the page closes by itself.
            viewModel.saving.value -> Unit
            !viewModel.hasChanges(texts()) -> finish()
            else -> OneDialog(this)
                .setMessage(R.string.edit_song_leave)
                .setNeutralButton(R.string.queue_cancel, null)
                .setNegativeButton(R.string.edit_song_discard) { _, _ -> finish() }
                .setPositiveButton(R.string.edit_song_save) { _, _ -> save() }
                .show()
        }
    }

    private fun say(text: Int) = findViewById<View>(R.id.edit_stage).snack(text)

    /** The page goes at once: what it has to say stands over whatever is under it. */
    private fun leaveSaying(text: Int) {
        Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
        finish()
    }

    /** Folding opens the page again in its other form: what was typed goes along. */
    override fun onReopen() {
        if (filled) carried = Carried(uri, texts(), viewModel.cover.value)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_FILLED, filled)
        outState.putBoolean(KEY_WAITING, waiting)
        outState.putInt(
            KEY_COVER,
            when (viewModel.cover.value) {
                CoverEdit.Keep -> 0
                CoverEdit.Remove -> COVER_REMOVED
                is CoverEdit.Replace -> COVER_CHOSEN
            },
        )
    }

    private class Row(val row: Int, val field: Int, val label: Int, val input: Int)

    private class Carried(val uri: Uri, val fields: Map<TagField, String>, val cover: CoverEdit)

    companion object {
        const val EXTRA_URI = "com.fahadali.onemusic.extra.EDIT_URI"
        const val EXTRA_PATH = "com.fahadali.onemusic.extra.EDIT_PATH"
        private const val KEY_FILLED = "filled"
        private const val KEY_WAITING = "waiting"
        private const val KEY_COVER = "cover"
        private const val COVER_REMOVED = 1
        private const val COVER_CHOSEN = 2
        private const val CAMERA_FILE = "camera.jpg"

        private var carried: Carried? = null

        private const val WORDS = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS
        private const val NUMBER = EditorInfo.TYPE_CLASS_NUMBER

        private val FIELDS = mapOf(
            TagField.TITLE to Row(R.id.edit_row_title, R.id.edit_title, R.string.edit_song_title, WORDS),
            TagField.ARTIST to Row(R.id.edit_row_artist, R.id.edit_artist, R.string.edit_song_artist, WORDS),
            TagField.ALBUM to Row(R.id.edit_row_album, R.id.edit_album, R.string.edit_song_album, WORDS),
            TagField.ALBUM_ARTIST to Row(R.id.edit_row_album_artist, R.id.edit_album_artist, R.string.edit_song_album_artist, WORDS),
            TagField.GENRE to Row(R.id.edit_row_genre, R.id.edit_genre, R.string.edit_song_genre, WORDS),
            TagField.YEAR to Row(R.id.edit_row_year, R.id.edit_year, R.string.edit_song_year, NUMBER),
            TagField.TRACK to Row(R.id.edit_row_track, R.id.edit_track, R.string.edit_song_track, NUMBER),
        )

        /** Whether [song]'s info can be edited: a file on the phone. */
        fun takes(song: Song): Boolean = song.localUri?.startsWith("content://") == true

        fun open(activity: Activity, song: Song) = SubPages.open(
            activity,
            Intent(activity, EditSongActivity::class.java).putExtra(EXTRA_URI, song.localUri).putExtra(EXTRA_PATH, song.localPath),
            SubPages.Place.MIDDLE,
        )

        /** [bytes] decoded no larger than about twice [sizePx]. */
        private fun decode(bytes: ByteArray, sizePx: Int): android.graphics.Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inSampleSize = (minOf(options.outWidth, options.outHeight) / sizePx).coerceAtLeast(1)
            options.inJustDecodeBounds = false
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }
}
