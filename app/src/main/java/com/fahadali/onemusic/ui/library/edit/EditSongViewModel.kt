package com.fahadali.onemusic.ui.library.edit

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.tags.CoverPicture
import com.fahadali.onemusic.tags.SongEdits
import com.fahadali.onemusic.tags.SongFileEditor
import com.fahadali.onemusic.tags.SongFileEditor.CoverEdit
import com.fahadali.onemusic.tags.SongTags
import com.fahadali.onemusic.tags.TagField
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Edit song info page: the song's tags as read from its file, the cover chosen, and saving. */
class EditSongViewModel(
    private val app: Application,
    private val edits: SongEdits,
    private val appScope: CoroutineScope,
    private val uri: Uri,
    private val path: String?,
) : ViewModel() {

    sealed interface Page {
        data object Loading : Page
        data object Unreadable : Page

        /** The last save of this song was cut short: that comes first. */
        data object Unfinished : Page
        class Ready(val loaded: SongFileEditor.Loaded) : Page
    }

    private val mutablePage = MutableStateFlow<Page>(Page.Loading)
    val page: StateFlow<Page> = mutablePage.asStateFlow()

    private val mutableCover = MutableStateFlow<CoverEdit>(CoverEdit.Keep)
    val cover: StateFlow<CoverEdit> = mutableCover.asStateFlow()

    private val mutableSaving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = mutableSaving.asStateFlow()

    private val outcomes = Channel<SongFileEditor.Result>(Channel.BUFFERED)

    /** How each save went, once each. */
    val results = outcomes.receiveAsFlow()

    private val unread = Channel<Unit>(Channel.CONFLATED)

    /** A chosen picture couldn't be read. */
    val pictureFailures = unread.receiveAsFlow()

    /** The picture chosen, kept beside the page in case Android closes the app behind one of its own dialogs. */
    private val chosen = File(app.cacheDir, "chosen-cover.jpg")

    init {
        viewModelScope.launch {
            mutablePage.value = if (edits.unfinished(uri)) Page.Unfinished else edits.load(uri)?.let(Page::Ready) ?: Page.Unreadable
        }
    }

    fun setCover(edit: CoverEdit) {
        mutableCover.value = edit
    }

    /** The picture chosen before the app was closed. */
    fun restoreCover() {
        runCatching { chosen.readBytes() }.getOrNull()?.let { setCover(CoverEdit.Replace(it)) }
    }

    /** Reads [picture] and makes it the cover; [done] once it is, or couldn't be. */
    fun choosePicture(picture: Uri, done: () -> Unit) {
        viewModelScope.launch {
            val jpeg = CoverPicture.from(app.contentResolver, picture)
            if (jpeg == null) {
                unread.trySend(Unit)
            } else {
                withContext(Dispatchers.IO) { runCatching { chosen.writeBytes(jpeg) } }
                setCover(CoverEdit.Replace(jpeg))
            }
            done()
        }
    }

    private fun changes(fields: Map<TagField, String>): Map<TagField, String> =
        (page.value as? Page.Ready)?.let { SongTags.changed(it.loaded.fields, fields) }.orEmpty()

    /** Whether [fields] or the cover differ from the file. */
    fun hasChanges(fields: Map<TagField, String>): Boolean = cover.value != CoverEdit.Keep || changes(fields).isNotEmpty()

    /** Saves [fields] and the cover. It runs to its end even if the page goes away meanwhile. */
    fun save(fields: Map<TagField, String>) {
        val changes = changes(fields)
        val cover = cover.value
        run { edits.save(uri, path, changes, cover) }
    }

    /** Finishes a save that was cut short, just now or the last time the app ran. */
    fun finishSaving() = run {
        edits.finish(uri, path)
    }

    private fun run(save: suspend () -> SongFileEditor.Result) {
        if (saving.value) return
        mutableSaving.value = true
        val work = appScope.async { save() }
        viewModelScope.launch {
            val result = runCatching { work.await() }.getOrDefault(SongFileEditor.Result.Failed)
            mutableSaving.value = false
            outcomes.trySend(result)
        }
    }

    companion object {
        fun factory(uri: Uri, path: String?) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                EditSongViewModel(app, app.graph.songEdits, app.graph.appScope, uri, path)
            }
        }
    }
}
