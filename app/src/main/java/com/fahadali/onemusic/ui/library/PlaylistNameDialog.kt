package com.fahadali.onemusic.ui.library

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.os.bundleOf
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.LifecycleOwner
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.youtube.model.PlaylistPrivacy

/**
 * The dialogs of [PlaylistDialogs] over the pages that are made again when the phone is folded or turned: New playlist, Rename and New
 * YouTube Music playlist (its name, then who can see it). They stay, with what has been typed. The page that asked hears the answer under
 * its own name ([listen]), whether it is still the one that asked or the one made after it.
 */
class PlaylistNameDialog : AppCompatDialogFragment() {

    /** What the dialog said: a [name] for a new playlist or for the one called [id], or that it should fill itself ([smart]). */
    class Answer(val name: String, val id: String?, val privacy: PlaylistPrivacy?, val smart: Boolean)

    private val kind: Kind get() = Kind.entries[requireArguments().getInt(KIND)]
    private val text: String get() = requireArguments().getString(TEXT).orEmpty()
    private val taken: List<String> get() = requireArguments().getStringArrayList(TAKEN).orEmpty()
    private var opener: View? = null
    private var ready: (() -> Unit)? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        if (kind == Kind.PRIVACY) return PlaylistDialogs.privacy(context) { answer(text, it) }
        val (title, confirm) = when (kind) {
            Kind.RENAME -> R.string.playlist_rename_title to R.string.playlist_rename_confirm
            Kind.ONLINE -> R.string.playlists_new_online to R.string.playlist_create
            else -> R.string.playlist_new_title to R.string.playlist_create
        }
        val other = if (kind == Kind.NEW_OR_SMART) R.string.smart_new to { answer("", smart = true) } else null
        val (dialog, ready) = PlaylistDialogs.make(context, title, confirm, text, taken, opener, other = other, done = ::named)
        this.ready = ready
        return dialog
    }

    private fun named(name: String) {
        when (kind) {
            Kind.RENAME -> if (name != text) answer(name)
            Kind.ONLINE -> open(parentFragmentManager, key(), Kind.PRIVACY, name)
            else -> answer(name)
        }
    }

    private fun answer(name: String, privacy: PlaylistPrivacy? = null, smart: Boolean = false) = parentFragmentManager.setFragmentResult(
        key(), bundleOf(TEXT to name, ID to requireArguments().getString(ID), PRIVACY to privacy?.name, SMART to smart),
    )

    private fun key() = requireArguments().getString(KEY).orEmpty()

    override fun onStart() {
        super.onStart()
        ready?.invoke()
        ready = null
    }

    /** Which of them was picked in the list of who can see it stays as well. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (kind == Kind.PRIVACY) (dialog as? AlertDialog)?.listView?.let { outState.putInt(PRIVACY, it.checkedItemPosition) }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        opener = null
    }

    private enum class Kind { NEW, NEW_OR_SMART, RENAME, ONLINE, PRIVACY }

    companion object {
        private const val KEY = "key"
        private const val KIND = "kind"
        private const val TEXT = "text"
        private const val TAKEN = "taken"
        private const val ID = "id"
        private const val PRIVACY = "privacy"
        private const val SMART = "smart"

        /** The page [key] (its own name, the same once it is made again) hears what the dialogs it opened said, while [owner] is there. */
        fun listen(at: FragmentManager, key: String, owner: LifecycleOwner, told: (Answer) -> Unit) = at.setFragmentResultListener(key, owner) { _, said ->
            val privacy = said.getString(PRIVACY)?.let(PlaylistPrivacy::valueOf)
            told(Answer(said.getString(TEXT).orEmpty(), said.getString(ID), privacy, said.getBoolean(SMART)))
        }

        /** New playlist, the field filled with the next free name after [titles]; [smart]: one that fills itself is offered too. */
        fun create(at: FragmentManager, key: String, titles: Collection<String>, word: String, smart: Boolean = false) =
            open(at, key, if (smart) Kind.NEW_OR_SMART else Kind.NEW, PlaylistStore.nextDefaultName(titles, word), titles)

        /** New YouTube Music playlist: its name, then who can see it. */
        fun createOnline(at: FragmentManager, key: String, titles: Collection<String>, word: String) =
            open(at, key, Kind.ONLINE, PlaylistStore.nextDefaultName(titles, word), titles)

        /** Rename the playlist [id] called [current] (said only when the name changed); [by]: what the dialog was opened from. */
        fun rename(at: FragmentManager, key: String, id: String?, current: String, titles: Collection<String> = emptyList(), by: View? = null) =
            open(at, key, Kind.RENAME, current, titles - current, id, by)

        private fun open(
            at: FragmentManager, key: String, kind: Kind, text: String, taken: Collection<String> = emptyList(), id: String? = null, by: View? = null,
        ) {
            if (at.isStateSaved) return
            PlaylistNameDialog().apply {
                arguments = bundleOf(KEY to key, KIND to kind.ordinal, TEXT to text, TAKEN to ArrayList(taken), ID to id)
                opener = by
            }.show(at, "playlist_name")
        }
    }
}
