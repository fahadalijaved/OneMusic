package com.fahadali.onemusic.open

import android.content.ClipDescription
import android.net.Uri
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.snack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Audio files dragged over from another app (My Files beside OneMusic in split screen, a desktop window) and let go anywhere on it: they
 * play, in the order they were picked, and Now Playing rises. While they are over it a card says so.
 */
class FileDrop(private val activity: AppCompatActivity, private val root: ViewGroup = activity.findViewById(android.R.id.content)) : View.OnDragListener {

    private val resources get() = activity.resources

    private var card: View? = null

    init {
        root.setOnDragListener(this)
    }

    override fun onDrag(view: View, event: DragEvent): Boolean {
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> return takes(event.clipDescription)
            DragEvent.ACTION_DRAG_ENTERED -> show(true)
            DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> show(false)
            DragEvent.ACTION_DROP -> {
                show(false)
                val clip = event.clipData ?: return false
                val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                if (uris.isEmpty()) return false
                // Lets the files be read; kept for OneMusic itself, as with one that is opened, since playback outlasts this screen.
                val permission = activity.requestDragAndDropPermissions(event)
                Haptics.tick(root)
                play(uris) { permission?.release() }
            }
        }
        return true
    }

    private fun play(uris: List<Uri>, done: () -> Unit) {
        val graph = activity.graph
        uris.forEach(graph.musicRequests::keepAccess)
        graph.appScope.launch(Dispatchers.Main) {
            val playing = try {
                graph.musicRequests.play(uris)
            } finally {
                done()
            }
            if (playing) graph.askForPlayer() else activity.snack(R.string.open_file_failed)
        }
    }

    internal fun show(on: Boolean) {
        if (on && card == null) {
            // A dialog's own surface: raised off the page in dark mode, with its edge lit.
            val dialog = TypedValue().also { activity.theme.resolveAttribute(androidx.appcompat.R.attr.alertDialogTheme, it, true) }.resourceId
            card = LayoutInflater.from(ContextThemeWrapper(activity, dialog)).inflate(R.layout.view_file_drop, root, false).also {
                val panel = it.findViewById<View>(R.id.file_drop_card)
                panel.foreground = EdgeLight(panel.context, resources.getDimension(androidx.appcompat.R.dimen.sesl_dialog_background_corner_radius))
                root.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        val card = card ?: return
        card.animate().cancel()
        if (on) {
            card.isVisible = true
            card.alpha = 0f
            card.animate().alpha(1f).setDuration(FADE_MS).start()
        } else {
            card.animate().alpha(0f).setDuration(GO_MS).withEndAction { card.isVisible = false }.start()
        }
    }

    companion object {
        private const val FADE_MS = 150L
        private const val GO_MS = 100L

        /** Whether what is being dragged is audio. A file manager may name every file's type, or say only "audio". */
        internal fun takes(dragged: ClipDescription?): Boolean =
            dragged != null && (dragged.hasMimeType("audio/*") || dragged.hasMimeType("application/ogg") || dragged.hasMimeType("application/x-flac"))
    }
}
