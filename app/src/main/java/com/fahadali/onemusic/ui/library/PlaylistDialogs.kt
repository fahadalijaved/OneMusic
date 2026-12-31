package com.fahadali.onemusic.ui.library

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.youtube.model.PlaylistPrivacy
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.google.android.material.textfield.TextInputLayout

/**
 * The playlist name dialogs: New playlist (the field filled with the next free "Playlist N", all of it selected) and Rename. Pages that
 * are made again when the phone is folded open them through [PlaylistNameDialog]. The confirm button is off while the name is blank, taken, too long or has a sign it can't have, and the reason stands under the field; the
 * keyboard comes up with the dialog.
 */
object PlaylistDialogs {

    /** Who can see a new YouTube Music playlist: Private, Unlisted or Public. */
    internal fun privacy(context: Context, chosen: (PlaylistPrivacy) -> Unit): AlertDialog {
        val choices = PlaylistPrivacy.entries
        val labels = choices.map {
            context.getString(
                when (it) {
                    PlaylistPrivacy.PRIVATE -> R.string.playlist_privacy_private
                    PlaylistPrivacy.UNLISTED -> R.string.playlist_privacy_unlisted
                    PlaylistPrivacy.PUBLIC -> R.string.playlist_privacy_public
                },
            )
        }.toTypedArray()
        return OneDialog(context)
            .setTitle(R.string.playlist_privacy_title)
            .setSingleChoiceItems(labels, 0, null)
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.playlist_create) { dialog, _ -> chosen(choices[(dialog as AlertDialog).listView.checkedItemPosition.coerceAtLeast(0)]) }
            .create()
    }

    /**
     * Rename the playlist called [current]; [rename] gets the new name (only when it changed). [titles]: the names in use; [by]: what the
     * dialog was opened from.
     */
    fun rename(context: Context, current: String, titles: Collection<String> = emptyList(), by: View? = null, rename: (String) -> Unit) {
        show(context, R.string.playlist_rename_title, R.string.playlist_rename_confirm, current, titles - current, by) { if (it != current) rename(it) }
    }

    /** Some words, or none, for [title] (part of an artist's name); [done] gets them. */
    fun words(context: Context, title: Int, hint: Int, text: String, done: (String) -> Unit) =
        show(context, title, android.R.string.ok, text, taken = null, by = null, hint = hint, done = done)

    private fun show(context: Context, title: Int, confirm: Int, text: String, taken: Collection<String>?, by: View?, hint: Int? = null, done: (String) -> Unit) {
        val (dialog, ready) = make(context, title, confirm, text, taken, by, hint, done = done)
        dialog.show()
        ready()
    }

    /**
     * The dialog, and what to do once it shows. [text] in the field to begin with; [taken] are the names it can't become (null: not a name,
     * anything and nothing will do). [other]: a third button and what it does.
     */
    internal fun make(
        context: Context, title: Int, confirm: Int, text: String, taken: Collection<String>?, by: View?, hint: Int? = null,
        other: Pair<Int, () -> Unit>? = null, done: (String) -> Unit,
    ): Pair<AlertDialog, () -> Unit> {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_name, null)
        val box = content.findViewById<TextInputLayout>(R.id.name_box)
        val field = content.findViewById<EditText>(R.id.name_field)
        field.setText(text)
        hint?.let { field.hint = context.getString(it) }
        val dialog = OneDialog(context)
            .by(by)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(confirm) { _, _ -> field.text.toString().trim().takeIf { taken == null || it.isNotEmpty() }?.let(done) }
            .apply { other?.let { (name, act) -> setNeutralButton(name) { _, _ -> act() } } }
            .create()
        return dialog to { ready(dialog, box, field, text, taken) }
    }

    private fun ready(dialog: AlertDialog, box: TextInputLayout, field: EditText, text: String, taken: Collection<String>?) {
        val context = dialog.context
        // The field was not there when the dialog was made: let it raise the keyboard.
        dialog.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun look() {
            if (taken == null) return
            val name = field.text.toString().trim()
            val wrong = when (val fault = faultOf(name, text, taken)) {
                null -> null
                is Fault.Taken -> context.getString(R.string.playlist_name_taken, name)
                is Fault.TooLong -> context.resources.getQuantityString(R.plurals.playlist_name_long, fault.most, fault.most)
                is Fault.Sign -> context.getString(R.string.playlist_name_sign, fault.sign.toString())
            }
            box.error = wrong
            if (wrong == null) box.isErrorEnabled = false
            ok.isEnabled = name.isNotEmpty() && wrong == null
        }
        look()
        field.doAfterTextChanged { look() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE && ok.isEnabled) {
                ok.performClick()
                true
            } else {
                false
            }
        }
        field.requestFocus()
    }

    /** Why a playlist can't be called something. */
    internal sealed interface Fault {
        data object Taken : Fault
        data class TooLong(val most: Int) : Fault
        data class Sign(val sign: Char) : Fault
    }

    /**
     * What is wrong with [name] for a playlist called [before] until now, or null. What it had already it may keep: a playlist from
     * YouTube Music can have a longer name, or signs a new one can't have.
     */
    internal fun faultOf(name: String, before: String, taken: Collection<String>): Fault? {
        val most = maxOf(MAX_LENGTH, before.length)
        val sign = name.firstOrNull { it in WRONG_SIGNS && it !in before }
        return when {
            name.length > most -> Fault.TooLong(most)
            sign != null -> Fault.Sign(sign)
            taken.any { it.equals(name, ignoreCase = true) } -> Fault.Taken
            else -> null
        }
    }

    private const val MAX_LENGTH = 50

    /** Signs a file can't have in its name: playlists are saved as files too. */
    private const val WRONG_SIGNS = "*/\\?:<>|\""
}
